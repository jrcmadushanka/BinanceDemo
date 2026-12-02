package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.Ticker24h
import com.civdevops.binancedemo.domain.money.Decimal
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.decimal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A 2xx body that isn't what the endpoint should return, e.g. captive portal HTML. */
class InvalidResponseException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Symbol status and the REQUEST_WEIGHT limit from `exchangeInfo`. */
data class ExchangeInfo(val symbolStatus: String, val weightLimitPerMinute: Int?) {
    val trading: Boolean get() = symbolStatus == STATUS_TRADING

    companion object {
        const val STATUS_TRADING = "TRADING"
    }
}

/** Why a stream message was dropped. We count these but they never kill the stream. */
enum class DropReason { MALFORMED, UNKNOWN_STREAM, WRONG_SYMBOL, INVALID_PRICE, OUT_OF_ORDER }

/** One message from the combined stream, picked by its `stream` name. */
sealed interface StreamMessage {
    data class AggTrade(val price: Price, val aggTradeId: Long, val tradeTime: Long) : StreamMessage

    data class Kline(val candle: Candle) : StreamMessage

    data class Ticker(val ticker: Ticker24h) : StreamMessage

    /** Binance is about to close this connection, so open a new one now. */
    data object ServerShutdown : StreamMessage

    data class Dropped(val reason: DropReason) : StreamMessage
}

/**
 * JSON parsers for Binance. They take a `String` and read numbers straight from the JSON text, so a
 * price never goes through a Double. `"65210.45"` and `65210.45` both end up as a decimal.
 */
@Suppress("TooManyFunctions") // lots of small JSON helpers, easier to keep them together
object BinanceParsers {

    private val json = Json { isLenient = false }

    fun parseServerTime(body: String): Long = rest(body) { obj(it).long("serverTime") }

    /**
     * Kline rows are mixed arrays `[openTime, open, high, low, close, volume, closeTime, …]`. REST
     * rows have no closed flag, so we treat a candle as closed once its close time is before
     * [nowServerMillis].
     */
    fun parseKlines(body: String, nowServerMillis: Long): List<Candle> = rest(body) { root ->
        (root as? JsonArray ?: invalid("klines is not an array")).map { row ->
            val cells = row as? JsonArray ?: invalid("kline row is not an array")
            if (cells.size < KLINE_MIN_CELLS) invalid("kline row has ${cells.size} cells")
            val closeTime = cells[KLINE_CLOSE_TIME].longValue()
            candle(
                openTime = cells[KLINE_OPEN_TIME].longValue(),
                open = cells[KLINE_OPEN].text(),
                high = cells[KLINE_HIGH].text(),
                low = cells[KLINE_LOW].text(),
                close = cells[KLINE_CLOSE].text(),
                volume = cells[KLINE_VOLUME].text(),
                closeTime = closeTime,
                closed = closeTime < nowServerMillis,
            ) ?: invalid("kline row has an invalid price")
        }
    }

    fun parseTicker(body: String): Ticker24h = rest(body) { root ->
        val o = obj(root)
        if (o.string("symbol") != BINANCE_SYMBOL) invalid("ticker for another symbol")
        ticker(o.text("priceChangePercent"), o.text("highPrice"), o.text("lowPrice"), o.text("volume"))
            ?: invalid("ticker has an invalid price")
    }

    fun parseExchangeInfo(body: String): ExchangeInfo = rest(body) { root ->
        val o = obj(root)
        val symbol = (o["symbols"] as? JsonArray)
            ?.map { obj(it) }
            ?.firstOrNull { it.string("symbol") == BINANCE_SYMBOL }
            ?: invalid("exchangeInfo has no $BINANCE_SYMBOL")
        val weightLimit = (o["rateLimits"] as? JsonArray)
            ?.map { obj(it) }
            ?.firstOrNull {
                it.string("rateLimitType") == "REQUEST_WEIGHT" &&
                    it.string("interval") == "MINUTE" &&
                    it.long("intervalNum") == 1L
            }
            ?.long("limit")
            ?.toInt()
        ExchangeInfo(symbol.string("status"), weightLimit)
    }

    /** Never throws, anything weird becomes [StreamMessage.Dropped]. */
    fun parseStreamMessage(text: String): StreamMessage = try {
        val envelope = json.parseToJsonElement(text) as? JsonObject
        val stream = (envelope?.get("stream") as? JsonPrimitive)?.takeIf { it.isString }?.content
        val data = envelope?.get("data") as? JsonObject
        if (stream == null || data == null) StreamMessage.Dropped(DropReason.MALFORMED) else route(stream, data)
    } catch (_: IllegalArgumentException) {
        // kotlinx.serialization throws SerializationException (an IllegalArgumentException) for bad
        // JSON.
        StreamMessage.Dropped(DropReason.MALFORMED)
    } catch (_: ParseFailure) {
        StreamMessage.Dropped(DropReason.MALFORMED)
    }

    private fun route(stream: String, data: JsonObject): StreamMessage = when (stream) {
        STREAM_AGG_TRADE -> symbolChecked(data) { aggTrade(it) }
        STREAM_KLINE -> symbolChecked(data) { kline(it) }
        STREAM_TICKER -> symbolChecked(data) { streamTicker(it) }
        STREAM_SERVER_SHUTDOWN -> StreamMessage.ServerShutdown
        else -> StreamMessage.Dropped(DropReason.UNKNOWN_STREAM)
    }

    private inline fun symbolChecked(data: JsonObject, parse: (JsonObject) -> StreamMessage): StreamMessage =
        if (data.string("s") != BINANCE_SYMBOL) StreamMessage.Dropped(DropReason.WRONG_SYMBOL) else parse(data)

    private fun aggTrade(data: JsonObject): StreamMessage {
        val price = positivePrice(data.text("p")) ?: return StreamMessage.Dropped(DropReason.INVALID_PRICE)
        return StreamMessage.AggTrade(price, data.long("a"), data.long("T"))
    }

    private fun kline(data: JsonObject): StreamMessage {
        val k = data["k"] as? JsonObject ?: throw ParseFailure("kline without k")
        if (k.string("s") != BINANCE_SYMBOL) return StreamMessage.Dropped(DropReason.WRONG_SYMBOL)
        val closed = (k["x"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()
            ?: throw ParseFailure("kline without a boolean x")
        val candle = candle(
            openTime = k.long("t"),
            open = k.text("o"),
            high = k.text("h"),
            low = k.text("l"),
            close = k.text("c"),
            volume = k.text("v"),
            closeTime = k.long("T"),
            closed = closed,
        )
        return candle?.let { StreamMessage.Kline(it) } ?: StreamMessage.Dropped(DropReason.INVALID_PRICE)
    }

    private fun streamTicker(data: JsonObject): StreamMessage =
        ticker(data.text("P"), data.text("h"), data.text("l"), data.text("v"))
            ?.let { StreamMessage.Ticker(it) }
            ?: StreamMessage.Dropped(DropReason.INVALID_PRICE)

    @Suppress("LongParameterList")
    private fun candle(
        openTime: Long,
        open: String,
        high: String,
        low: String,
        close: String,
        volume: String,
        closeTime: Long,
        closed: Boolean,
    ): Candle? {
        val prices = listOf(open, high, low, close).mapNotNull { positivePrice(it) }
        return prices.takeIf { it.size == OHLC }?.let { (o, h, l) ->
            Candle(openTime, o, h, l, prices.last(), number(volume), closeTime, closed)
        }
    }

    private fun ticker(changePercent: String, high: String, low: String, volume: String): Ticker24h? {
        val highPrice = positivePrice(high)
        val lowPrice = positivePrice(low)
        return if (highPrice == null || lowPrice == null) {
            null
        } else {
            Ticker24h(number(changePercent), highPrice, lowPrice, number(volume))
        }
    }

    /** Price at the 0.01 tick and above zero, or null. */
    private fun positivePrice(text: String): Price? = Price.parseOrNull(text)?.takeIf { it.isPositive }

    private fun number(text: String): Decimal = try {
        decimal(text)
    } catch (e: NumberFormatException) {
        throw ParseFailure("not a number: $text", e)
    }

    private inline fun <T> rest(body: String, parse: (JsonElement) -> T): T = try {
        parse(json.parseToJsonElement(body))
    } catch (e: IllegalArgumentException) {
        throw InvalidResponseException("malformed body", e)
    } catch (e: ParseFailure) {
        throw InvalidResponseException(e.message.orEmpty(), e)
    }

    private fun invalid(message: String): Nothing = throw ParseFailure(message)

    private fun obj(element: JsonElement): JsonObject = element as? JsonObject ?: invalid("not an object")

    private fun JsonObject.primitive(key: String): JsonPrimitive =
        this[key]?.takeIf { it !is JsonNull } as? JsonPrimitive ?: invalid("missing $key")

    private fun JsonObject.string(key: String): String = primitive(key).takeIf { it.isString }?.content
        ?: invalid("$key is not a string")

    /** Binance sends some numbers as JSON numbers and some as strings, this handles both. */
    private fun JsonObject.text(key: String): String = primitive(key).text()

    private fun JsonObject.long(key: String): Long = primitive(key).longValue()

    private fun JsonElement.text(): String {
        val p = this as? JsonPrimitive ?: invalid("not a primitive")
        if (p is JsonNull) invalid("null")
        if (!p.isString && p.content.toBooleanStrictOrNull() != null) invalid("boolean where a number belongs")
        return p.content
    }

    private fun JsonElement.longValue(): Long = text().toLongOrNull() ?: invalid("not a whole number")

    /** Only used inside this object, never thrown out of it. */
    private class ParseFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

    private const val STREAM_AGG_TRADE = "btcusdt@aggTrade"
    private const val STREAM_KLINE = "btcusdt@kline_1m"
    private const val STREAM_TICKER = "btcusdt@ticker"
    private const val STREAM_SERVER_SHUTDOWN = "!serverShutdown"

    private const val KLINE_OPEN_TIME = 0
    private const val KLINE_OPEN = 1
    private const val KLINE_HIGH = 2
    private const val KLINE_LOW = 3
    private const val KLINE_CLOSE = 4
    private const val KLINE_VOLUME = 5
    private const val KLINE_CLOSE_TIME = 6
    private const val KLINE_MIN_CELLS = 7
    private const val OHLC = 4
}
