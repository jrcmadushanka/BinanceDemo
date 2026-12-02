package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.market.ratelimit.RequestKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet

const val BINANCE_SYMBOL = "BTCUSDT"

/** Combined stream, so one connection gives us the price, candles and 24h stats. */
const val BINANCE_STREAM_PATH = "/stream?streams=btcusdt@aggTrade/btcusdt@kline_1m/btcusdt@ticker"

/** REST endpoints we're allowed to call. You can't build a request for anything else. */
enum class BinanceEndpoint(val path: String, val weight: Int) {
    PING("/api/v3/ping", 1),
    TIME("/api/v3/time", 1),
    EXCHANGE_INFO("/api/v3/exchangeInfo", 20),
    KLINES("/api/v3/klines", 2),
    TICKER_24H("/api/v3/ticker/24hr", 2),
}

/**
 * One allowed GET request. The constructor is private so the factory functions below are the only
 * way to make one. The symbol is always set because `ticker/24hr` without it costs 80 weight.
 */
class BinanceRequest private constructor(
    val endpoint: BinanceEndpoint,
    val kind: RequestKind,
    private val params: List<Pair<String, String>>,
) {
    /** Path plus query, e.g. `/api/v3/klines?symbol=BTCUSDT&interval=1m&limit=200`. */
    val target: String = if (params.isEmpty()) {
        endpoint.path
    } else {
        endpoint.path + params.joinToString("&", prefix = "?") { (key, value) -> "$key=$value" }
    }

    /** Value of query param [name], or null. */
    fun param(name: String): String? = params.firstOrNull { it.first == name }?.second

    override fun equals(other: Any?): Boolean = other is BinanceRequest && other.target == target && other.kind == kind

    override fun hashCode(): Int = 31 * target.hashCode() + kind.hashCode()

    override fun toString(): String = "GET $target ($kind)"

    companion object {
        fun ping() = BinanceRequest(BinanceEndpoint.PING, RequestKind.ESSENTIAL, emptyList())

        /** Server time. When sent as [RequestKind.PROBE] it's the one request allowed after a cooldown. */
        fun time(kind: RequestKind = RequestKind.ESSENTIAL) = BinanceRequest(BinanceEndpoint.TIME, kind, emptyList())

        fun exchangeInfo() =
            BinanceRequest(BinanceEndpoint.EXCHANGE_INFO, RequestKind.NON_ESSENTIAL, listOf("symbol" to BINANCE_SYMBOL))

        /** Chart history. With [startTime] it fills a gap. Always essential. */
        fun klines(interval: CandleInterval, limit: Int, startTime: Long? = null): BinanceRequest {
            require(limit in 1..MAX_KLINES_LIMIT) { "limit must be 1..$MAX_KLINES_LIMIT, was $limit" }
            val params = buildList {
                add("symbol" to BINANCE_SYMBOL)
                add("interval" to interval.code)
                if (startTime != null) add("startTime" to startTime.toString())
                add("limit" to limit.toString())
            }
            return BinanceRequest(BinanceEndpoint.KLINES, RequestKind.ESSENTIAL, params)
        }

        fun ticker24h() =
            BinanceRequest(BinanceEndpoint.TICKER_24H, RequestKind.NON_ESSENTIAL, listOf("symbol" to BINANCE_SYMBOL))

        /** Max page size Binance allows for klines. */
        const val MAX_KLINES_LIMIT = 1_000
    }
}

/**
 * Network allowlist: HTTPS to the Binance hosts, only on the allowed REST paths and the stream
 * path. WebSocket URLs get checked as https (that's how OkHttp sends the handshake). This is a
 * backup check, [BinanceRequest]'s private constructor should already stop anything else.
 */
class BinanceAllowlist(hosts: List<BinanceHost> = BinanceHosts.DEFAULT) {
    private val origins: Set<String> = hosts.flatMap { listOf(it.rest, it.ws) }.map(::httpOrigin).toSet()
    private val paths: Set<String> = BinanceEndpoint.entries.map { it.path }.toSet() + STREAM_PATH

    /** [scheme] is what OkHttp reports (`https` for a `wss` handshake), [port] is the actual port. */
    fun allows(scheme: String, host: String, port: Int, path: String): Boolean =
        "$scheme://$host:$port" in origins && path in paths

    private fun httpOrigin(url: String): String {
        val secure = url.startsWith("https://") || url.startsWith("wss://")
        val rest = url.substringAfter("://")
        val host = rest.substringBefore(':').substringBefore('/')
        val explicitPort = rest.substringAfter(':', "").substringBefore('/').toIntOrNull()
        val port = explicitPort ?: if (secure) HTTPS_PORT else HTTP_PORT
        return "${if (secure) "https" else "http"}://$host:$port"
    }

    private companion object {
        const val STREAM_PATH = "/stream"
        const val HTTPS_PORT = 443
        const val HTTP_PORT = 80
    }
}

/** A REST host and its matching WebSocket host. */
data class BinanceHost(val rest: String, val ws: String)

/**
 * Which host pair we're using. Starts on the market data hosts and only moves to the next pair when
 * a connection fails. It never goes back during the session, and 429, 418, 403 or 451 don't move
 * it.
 */
class BinanceHosts(private val hosts: List<BinanceHost> = DEFAULT) {
    init {
        require(hosts.isNotEmpty()) { "at least one host is required" }
        require(hosts.distinct().size == hosts.size) { "hosts must be distinct" }
    }

    private val currentHost = MutableStateFlow(hosts.first())

    /** Shown in Settings > Diagnostics. */
    val current: StateFlow<BinanceHost> = currentHost.asStateFlow()

    /**
     * Call this when [failed] couldn't be reached. Moves to the next pair if [failed] is still the
     * current one and there is a next one. Returns true if the caller should retry on [current].
     */
    fun failover(failed: BinanceHost): Boolean {
        val now = currentHost.updateAndGet { host ->
            val next = hosts.getOrNull(hosts.indexOf(host) + 1)
            if (host == failed && next != null) next else host
        }
        return now != failed
    }

    companion object {
        val PRIMARY = BinanceHost("https://data-api.binance.vision", "wss://data-stream.binance.vision")
        val SECONDARY = BinanceHost("https://api.binance.com", "wss://stream.binance.com:9443")
        val DEFAULT = listOf(PRIMARY, SECONDARY)
    }
}
