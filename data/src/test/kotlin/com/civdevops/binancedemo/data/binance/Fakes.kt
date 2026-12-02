package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.data.binance.transport.HttpResponse
import com.civdevops.binancedemo.data.binance.transport.HttpTransport
import com.civdevops.binancedemo.data.binance.transport.SocketHandle
import com.civdevops.binancedemo.data.binance.transport.SocketListener
import com.civdevops.binancedemo.data.binance.transport.TransportFailure
import com.civdevops.binancedemo.data.binance.transport.WebSocketTransport
import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.CandleCache
import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.market.ratelimit.CooldownStore
import com.civdevops.binancedemo.domain.market.ratelimit.PersistedCooldown
import com.civdevops.binancedemo.domain.network.AppForeground
import com.civdevops.binancedemo.domain.network.ConnectivityMonitor
import com.civdevops.binancedemo.domain.network.NetworkStatus
import com.civdevops.binancedemo.domain.network.NetworkTransport
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.WallClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestCoroutineScheduler

/** Wall and monotonic time driven by the test scheduler, so `delay` and the clocks line up. */
class VirtualClock(private val scheduler: TestCoroutineScheduler, private val wallBase: Long = WALL_BASE) :
    WallClock,
    ElapsedClock {
    var wallOffset = 0L

    override fun nowMillis(): Long = wallBase + scheduler.currentTime + wallOffset

    override fun elapsedMillis(): Long = ELAPSED_BASE + scheduler.currentTime

    companion object {
        const val WALL_BASE = 1_764_500_000_000L
        const val ELAPSED_BASE = 1_000_000L
    }
}

val VALIDATED = NetworkStatus(true, true, false, false, NetworkTransport.WIFI)

class FakeConnectivity(initial: NetworkStatus = VALIDATED) : ConnectivityMonitor {
    override val status = MutableStateFlow(initial)
}

class FakeForeground(initial: Boolean = true) : AppForeground {
    override val foreground = MutableStateFlow(initial)
}

class InMemoryCooldownStore(var stored: PersistedCooldown? = null) : CooldownStore {
    var saves = 0

    override suspend fun load(): PersistedCooldown? = stored

    override suspend fun save(cooldown: PersistedCooldown?) {
        saves++
        stored = cooldown
    }
}

/**
 * Scripted HTTP. Each path (without query) has a queue of answers and the last one repeats. An
 * answer is either a response or a [TransportFailure] to throw. [gate] holds a request until it's
 * completed, so we can test concurrency and request sharing.
 */
class FakeHttp : HttpTransport {
    sealed interface Answer {
        data class Respond(val code: Int, val body: String, val headers: Map<String, String>) : Answer

        data class Fail(val failure: TransportFailure) : Answer
    }

    val requests = mutableListOf<String>()
    private val answers = mutableMapOf<String, ArrayDeque<Answer>>()
    var gate: CompletableDeferred<Unit>? = null
    var inFlight = 0
        private set
    var maxInFlight = 0
        private set

    fun respond(path: String, code: Int = 200, body: String = "{}", headers: Map<String, String> = emptyMap()) {
        answers.getOrPut(path) { ArrayDeque() }.addLast(Answer.Respond(code, body, headers))
    }

    /** Drops all answers queued for [path]. */
    fun clear(path: String) {
        answers.remove(path)
    }

    fun fail(path: String, failure: TransportFailure) {
        answers.getOrPut(path) { ArrayDeque() }.addLast(Answer.Fail(failure))
    }

    fun count(path: String): Int = requests.count { pathOf(it) == path }

    override suspend fun execute(baseUrl: String, request: BinanceRequest): HttpResponse {
        val url = baseUrl + request.target
        requests += url
        inFlight++
        maxInFlight = maxOf(maxInFlight, inFlight)
        try {
            gate?.await()
            val path = pathOf(url)
            val queue = answers[path] ?: error("no answer scripted for $path")
            val answer = if (queue.size > 1) queue.removeFirst() else queue.first()
            return when (answer) {
                is Answer.Respond -> HttpResponse(answer.code, answer.headers, answer.body)
                is Answer.Fail -> throw answer.failure
            }
        } finally {
            inFlight--
        }
    }
}

/** Sockets that the test controls by hand. */
class FakeSockets : WebSocketTransport {
    inner class Socket(val url: String, val listener: SocketListener) : SocketHandle {
        var closed = false
        var cancelled = false

        override fun close() {
            closed = true
        }

        override fun cancel() {
            cancelled = true
        }

        fun open() = listener.onOpen()

        fun send(text: String) = listener.onMessage(text)

        fun end(failure: TransportFailure? = null, status: Int? = null, retryAfter: String? = null) =
            listener.onClosed(failure, status, retryAfter)
    }

    val opened = mutableListOf<Socket>()

    val last: Socket get() = opened.last()

    override fun open(url: String, listener: SocketListener): SocketHandle = Socket(url, listener).also { opened += it }
}

fun pathOf(url: String): String = "/" + url.substringAfter("://").substringAfter('/').substringBefore('?')

const val TIME_BODY = """{"serverTime": 1764500000000}"""

class InMemoryCandleCache(initial: List<Candle> = emptyList()) : CandleCache {
    val stored = initial.associateBy { it.openTime }.toMutableMap()

    override suspend fun load(interval: CandleInterval) = stored.values.sortedBy { it.openTime }

    override suspend fun save(interval: CandleInterval, candles: List<Candle>) {
        candles.forEach { stored[it.openTime] = it }
    }
}

/** REST klines body with one flat candle per open time. */
fun klinesBody(vararg openTimes: Long): String = openTimes.joinToString(",", "[", "]") {
    """[$it,"100.00","100.00","100.00","100.00","1",${it + 59_999}]"""
}

const val EXCHANGE_INFO_TRADING = """{"symbols":[{"symbol":"BTCUSDT","status":"TRADING"}]}"""
const val TICKER_BODY =
    """{"symbol":"BTCUSDT","priceChangePercent":"1.00","highPrice":"2.00","lowPrice":"1.00","volume":"3"}"""
