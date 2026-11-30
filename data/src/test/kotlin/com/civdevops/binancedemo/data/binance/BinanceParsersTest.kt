package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.Ticker24h
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.decimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §11.1 message parsers. Frames follow the shapes in the Binance spot docs (web-socket-streams.md). */
class BinanceParsersTest {

    @Test
    fun aggTrade_envelope() {
        val frame = Frames.aggTrade(price = "65210.45000000", id = 42, time = 1_764_500_000_123)

        assertEquals(
            StreamMessage.AggTrade(Price.parse("65210.45"), 42, 1_764_500_000_123),
            BinanceParsers.parseStreamMessage(frame),
        )
    }

    @Test
    fun aggTrade_acceptsNumbersAsWellAsStrings_withoutFloatingPoint() {
        val frame = """{"stream":"btcusdt@aggTrade","data":{"e":"aggTrade","s":"BTCUSDT","a":"7","p":65210.45,"T":5}}"""

        assertEquals(StreamMessage.AggTrade(Price.parse("65210.45"), 7, 5), BinanceParsers.parseStreamMessage(frame))
    }

    @Test
    fun kline_envelope() {
        val frame = Frames.kline(openTime = 60_000, close = "101.50", closed = true)

        val expected = Candle(
            openTime = 60_000,
            open = Price.parse("100.00"),
            high = Price.parse("102.00"),
            low = Price.parse("99.00"),
            close = Price.parse("101.50"),
            volume = decimal("12.5"),
            closeTime = 119_999,
            closed = true,
        )
        assertEquals(StreamMessage.Kline(expected), BinanceParsers.parseStreamMessage(frame))
    }

    @Test
    fun ticker_envelope() {
        val expected = Ticker24h(decimal("-1.25"), Price.parse("66000.00"), Price.parse("64000.00"), decimal("1234.5"))

        assertEquals(StreamMessage.Ticker(expected), BinanceParsers.parseStreamMessage(Frames.ticker()))
    }

    @Test
    fun serverShutdown_isRecognised() {
        val frame = """{"stream":"!serverShutdown","data":{"e":"serverShutdown","E":1770123456789,"T":1770124000000}}"""

        assertEquals(StreamMessage.ServerShutdown, BinanceParsers.parseStreamMessage(frame))
    }

    @Test
    fun badFrames_areDropped_withAReason() {
        val cases = mapOf(
            "not json at all" to DropReason.MALFORMED,
            "<html>Sign in to Wi-Fi</html>" to DropReason.MALFORMED,
            """{"stream":"btcusdt@aggTrade"}""" to DropReason.MALFORMED,
            """["btcusdt@aggTrade"]""" to DropReason.MALFORMED,
            """{"stream":"btcusdt@depth","data":{"s":"BTCUSDT"}}""" to DropReason.UNKNOWN_STREAM,
            Frames.aggTrade(symbol = "ETHUSDT") to DropReason.WRONG_SYMBOL,
            Frames.aggTrade(price = "0") to DropReason.INVALID_PRICE,
            Frames.aggTrade(price = "-1.00") to DropReason.INVALID_PRICE,
            Frames.aggTrade(price = "65210.455") to DropReason.INVALID_PRICE,
            Frames.aggTrade(price = "abc") to DropReason.INVALID_PRICE,
            """{"stream":"btcusdt@aggTrade","data":{"s":"BTCUSDT","a":"x","p":"1.00","T":1}}""" to DropReason.MALFORMED,
            """{"stream":"btcusdt@aggTrade","data":{"s":"BTCUSDT","a":1,"p":true,"T":1}}""" to DropReason.MALFORMED,
            """{"stream":"btcusdt@aggTrade","data":{"s":"BTCUSDT","a":1,"p":null,"T":1}}""" to DropReason.MALFORMED,
            Frames.kline(close = "0") to DropReason.INVALID_PRICE,
            Frames.kline(symbol = "ETHUSDT") to DropReason.WRONG_SYMBOL,
            Frames.kline(closedJson = "\"true\"") to DropReason.MALFORMED,
            Frames.kline(volume = "lots") to DropReason.MALFORMED,
            Frames.ticker(high = "0") to DropReason.INVALID_PRICE,
        )

        cases.forEach { (frame, reason) ->
            assertEquals(frame, StreamMessage.Dropped(reason), BinanceParsers.parseStreamMessage(frame))
        }
    }

    @Test
    fun serverTime() {
        assertEquals(1_499_827_319_559, BinanceParsers.parseServerTime("""{"serverTime": 1499827319559}"""))
    }

    @Test
    fun klines_mixedTypeRows_closedByServerTime() {
        val body = """
            [
              [60000, "100.00000000", "102.00", "99.00", "101.50", "12.5", 119999, "1.0", 10, "1", "1", "0"],
              [120000, "101.50", "103.00", "101.00", "102.00", "3", 179999, "1.0", 10, "1", "1", "0"]
            ]
        """.trimIndent()

        val candles = BinanceParsers.parseKlines(body, nowServerMillis = 150_000)

        assertEquals(listOf(60_000L, 120_000L), candles.map { it.openTime })
        assertEquals(Price.parse("100.00"), candles[0].open)
        assertEquals(decimal("12.5"), candles[0].volume)
        assertTrue("before now: closed", candles[0].closed)
        assertFalse("still open", candles[1].closed)
    }

    @Test
    fun ticker24h_rest() {
        val body = """
            {"symbol":"BTCUSDT","priceChangePercent":"2.10","highPrice":"66000.00000000",
             "lowPrice":"64000.00","volume":"1234.5","lastPrice":"65000.00"}
        """.trimIndent()

        assertEquals(
            Ticker24h(decimal("2.10"), Price.parse("66000.00"), Price.parse("64000.00"), decimal("1234.5")),
            BinanceParsers.parseTicker(body),
        )
    }

    @Test
    fun exchangeInfo_statusAndMinuteWeightLimit() {
        val body = """
            {"rateLimits":[
               {"rateLimitType":"RAW_REQUESTS","interval":"MINUTE","intervalNum":5,"limit":61000},
               {"rateLimitType":"REQUEST_WEIGHT","interval":"MINUTE","intervalNum":1,"limit":6000}],
             "symbols":[{"symbol":"BTCUSDT","status":"HALT"}]}
        """.trimIndent()

        val info = BinanceParsers.parseExchangeInfo(body)

        assertEquals(ExchangeInfo("HALT", 6000), info)
        assertFalse(info.trading)
        assertTrue(ExchangeInfo("TRADING", null).trading)
    }

    @Test
    fun exchangeInfo_withoutAWeightLimit_leavesItUnknown() {
        val body = """{"symbols":[{"symbol":"BTCUSDT","status":"TRADING"}]}"""

        assertEquals(ExchangeInfo("TRADING", null), BinanceParsers.parseExchangeInfo(body))
    }

    @Test
    fun invalidRestBodies_areInvalidResponse() {
        val bad = listOf<() -> Any>(
            { BinanceParsers.parseServerTime("<html><body>Hotel Wi-Fi login</body></html>") },
            { BinanceParsers.parseServerTime("""{"serverTime":"soon"}""") },
            { BinanceParsers.parseServerTime("""{}""") },
            { BinanceParsers.parseServerTime("[]") },
            { BinanceParsers.parseKlines("""{"code":-1121}""", 0) },
            { BinanceParsers.parseKlines("""[[1,"1.00"]]""", 0) },
            { BinanceParsers.parseKlines("""[5]""", 0) },
            { BinanceParsers.parseKlines("""[[1,"0","1","1","1","1",2]]""", 0) },
            { BinanceParsers.parseKlines("""[[1,"1","1","1","1","x",2]]""", 0) },
            {
                BinanceParsers.parseTicker(
                    """{"symbol":"ETHUSDT","priceChangePercent":"1","highPrice":"1","lowPrice":"1","volume":"1"}""",
                )
            },
            {
                BinanceParsers.parseTicker(
                    """{"symbol":"BTCUSDT","priceChangePercent":"1","highPrice":"0","lowPrice":"1","volume":"1"}""",
                )
            },
            { BinanceParsers.parseExchangeInfo("""{"symbols":[]}""") },
            { BinanceParsers.parseExchangeInfo("""{"symbols":[{"symbol":"BTCUSDT"}]}""") },
            { BinanceParsers.parseExchangeInfo("""{}""") },
        )

        bad.forEachIndexed { index, parse ->
            val thrown = runCatching { parse() }.exceptionOrNull()
            assertTrue("case $index threw $thrown", thrown is InvalidResponseException)
        }
    }
}

/** Combined-stream frames shaped like the Binance spot docs. */
object Frames {
    fun aggTrade(price: String = "65000.00", id: Long = 1, time: Long = 1_000, symbol: String = "BTCUSDT") =
        """{"stream":"btcusdt@aggTrade","data":{"e":"aggTrade","E":$time,"s":"$symbol","a":$id,""" +
            """"p":"$price","q":"0.01","f":1,"l":1,"T":$time,"m":true,"M":true}}"""

    @Suppress("LongParameterList")
    fun kline(
        openTime: Long = 60_000,
        close: String = "101.50",
        closed: Boolean = false,
        symbol: String = "BTCUSDT",
        volume: String = "12.5",
        closedJson: String = closed.toString(),
    ) = """{"stream":"btcusdt@kline_1m","data":{"e":"kline","E":1,"s":"$symbol","k":{"t":$openTime,""" +
        """"T":${openTime + 59_999},"s":"$symbol","i":"1m","f":1,"L":2,"o":"100.00","c":"$close",""" +
        """"h":"102.00","l":"99.00","v":"$volume","n":2,"x":$closedJson,"q":"1","V":"1","Q":"1","B":"0"}}}"""

    fun ticker(high: String = "66000.00") =
        """{"stream":"btcusdt@ticker","data":{"e":"24hrTicker","E":1,"s":"BTCUSDT","p":"-800.00","P":"-1.25",""" +
            """"w":"65000","c":"65000.00","o":"65800.00","h":"$high","l":"64000.00","v":"1234.5","q":"1"}}"""
}
