package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.data.binance.transport.SocketHandle
import com.civdevops.binancedemo.data.binance.transport.SocketListener
import com.civdevops.binancedemo.data.binance.transport.TransportFailure
import com.civdevops.binancedemo.data.binance.transport.WebSocketTransport
import com.civdevops.binancedemo.domain.market.BINANCE_CHART_INITIAL_CANDLE_COUNT
import com.civdevops.binancedemo.domain.market.BINANCE_CHART_MAX_CACHED_CANDLES
import com.civdevops.binancedemo.domain.market.BINANCE_PRICE_STALE_TIMEOUT_MS
import com.civdevops.binancedemo.domain.market.BINANCE_WS_BACKGROUND_GRACE_SECONDS
import com.civdevops.binancedemo.domain.market.BINANCE_WS_FIRST_QUOTE_TIMEOUT_MS
import com.civdevops.binancedemo.domain.market.BINANCE_WS_RENEWAL_MINUTES
import com.civdevops.binancedemo.domain.market.BINANCE_WS_STALL_TIMEOUT_MS
import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.CandleCache
import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.market.CandleReducer
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.market.StreamState
import com.civdevops.binancedemo.domain.market.SuspendReason
import com.civdevops.binancedemo.domain.market.Ticker24h
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.market.stream.BackoffPolicy
import com.civdevops.binancedemo.domain.network.AppForeground
import com.civdevops.binancedemo.domain.network.ConnectivityMonitor
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.trading.Quote
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Stream timings (spec §6.11 constants). Tests may shorten them; production uses the defaults. */
data class StreamConfig(
    val staleMs: Long = BINANCE_PRICE_STALE_TIMEOUT_MS,
    val stallMs: Long = BINANCE_WS_STALL_TIMEOUT_MS,
    val firstQuoteMs: Long = BINANCE_WS_FIRST_QUOTE_TIMEOUT_MS,
    val renewalMs: Long = BINANCE_WS_RENEWAL_MINUTES * MILLIS_PER_MINUTE,
    val backgroundGraceMs: Long = BINANCE_WS_BACKGROUND_GRACE_SECONDS * MILLIS_PER_SECOND,
    val maxCandles: Int = BINANCE_CHART_MAX_CACHED_CANDLES,
    val initialCandles: Int = BINANCE_CHART_INITIAL_CANDLE_COUNT,
) {
    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
        const val MILLIS_PER_MINUTE = 60_000L
    }
}

/**
 * The one Binance WebSocket of the process (spec §3 #9, §7.5) and the market data behind it.
 *
 * Every input (gate changes, socket callbacks, timers, REST results) becomes an event on one channel,
 * handled by one coroutine, so the state machine has a single owner and needs no locks. Each socket
 * gets a generation id; callbacks from any other generation are dropped.
 *
 * Gate: a validated network ∧ the app in the foreground ∧ the gateway Open. While LIVE, a gateway
 * cooldown does not close the socket; going offline closes it at once; going to the background
 * closes it after a grace period.
 */
@Suppress("LongParameterList", "TooManyFunctions")
class MarketStreamManager(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val gateway: BinanceGateway,
    private val rest: BinanceRestApi,
    private val sockets: WebSocketTransport,
    private val connectivity: ConnectivityMonitor,
    private val foreground: AppForeground,
    private val candleCache: CandleCache,
    private val elapsed: ElapsedClock,
    private val serverClock: ServerClock,
    private val backoff: BackoffPolicy = BackoffPolicy(),
    private val config: StreamConfig = StreamConfig(),
) : MarketRepository {

    private val quoteState = MutableStateFlow<Quote?>(null)
    private val candleState = MutableStateFlow<List<Candle>>(emptyList())
    private val tickerState = MutableStateFlow<Ticker24h?>(null)
    private val stream = MutableStateFlow<StreamState>(StreamState.Idle)
    private val staleState = MutableStateFlow(false)
    private val haltedState = MutableStateFlow(false)
    private val dropped = MutableStateFlow(0L)

    override val quote: StateFlow<Quote?> = quoteState.asStateFlow()
    override val candles: StateFlow<List<Candle>> = candleState.asStateFlow()
    override val ticker: StateFlow<Ticker24h?> = tickerState.asStateFlow()
    override val streamState: StateFlow<StreamState> = stream.asStateFlow()
    override val stale: StateFlow<Boolean> = staleState.asStateFlow()
    override val halted: StateFlow<Boolean> = haltedState.asStateFlow()
    override val rateLimit: StateFlow<RateLimitState> get() = gateway.rateLimit

    /** Frames dropped by validation (spec §7.5), for Settings → Diagnostics. */
    val droppedMessages: StateFlow<Long> = dropped.asStateFlow()

    private sealed interface Event {
        data class Gate(val validated: Boolean, val foreground: Boolean, val open: Boolean, val block: Restriction?) :
            Event

        data class Message(val gen: Int, val text: String) : Event

        data class Closed(val gen: Int, val failure: TransportFailure?, val status: Int?, val retryAfter: String?) :
            Event

        data object Tick : Event

        data class History(val candles: List<Candle>, val replace: Boolean) : Event

        data class TickerLoaded(val ticker: Ticker24h) : Event

        data class Halt(val halted: Boolean) : Event

        data object Stop : Event

        data object Retry : Event
    }

    private class Socket(val gen: Int, val host: BinanceHost, val handle: SocketHandle, val openedAt: Long) {
        var liveSince: Long? = null
        var lastValidAt: Long = openedAt
        var firstQuoteAt: Long? = null
        var renewAt: Long = Long.MAX_VALUE
    }

    private val events = Channel<Event>(Channel.UNLIMITED)
    private val started = MutableStateFlow(false)

    // Owned by the event loop only.
    private var gate: Event.Gate? = null
    private var current: Socket? = null
    private var pending: Socket? = null
    private var nextGen = 0
    private var lastAttempt: Int? = null
    private var retryAt: Long? = null
    private var backgroundSince: Long? = null
    private var renewalFailures = 0
    private var lastAggTradeId: Long? = null
    private var sessionNeeded = true
    private var timerJob: Job? = null
    private var timerAt: Long? = null

    /** Starts the single owner (idempotent). Called once at application start. */
    fun start() {
        if (!started.compareAndSet(expect = false, update = true)) return
        scope.launch(dispatcher) { runLoop() }
    }

    override fun retry() {
        events.trySend(Event.Retry)
    }

    /** Closes the socket and returns to IDLE (spec §7.5). [start] may be called again. */
    fun stop() {
        events.trySend(Event.Stop)
    }

    private suspend fun runLoop() {
        candleState.value =
            CandleReducer.merge(candleCache.load(CandleInterval.ONE_MINUTE), emptyList(), config.maxCandles)
        coroutineScope {
            val gateWatcher = launch {
                combine(connectivity.status, foreground.foreground, gateway.rateLimit, gateway.restriction) {
                        network,
                        isForeground,
                        rateLimit,
                        block,
                    ->
                    Event.Gate(network.validated, isForeground, rateLimit == RateLimitState.Open, block)
                }.distinctUntilChanged().collect { events.send(it) }
            }
            for (event in events) {
                if (event == Event.Stop) {
                    closeAll(cancel = false)
                    stream.value = StreamState.Idle
                    timerJob?.cancel()
                    gateWatcher.cancel()
                    gate = null
                    started.value = false
                    return@coroutineScope
                }
                handle(event)
                armTimer()
            }
        }
    }

    private suspend fun handle(event: Event) {
        when (event) {
            is Event.Gate -> {
                gate = event
                reconcile()
            }

            is Event.Message -> onMessage(event)

            is Event.Closed -> onClosed(event)

            Event.Tick -> onTick()

            is Event.History -> onHistory(event)

            is Event.TickerLoaded -> if (tickerState.value == null) tickerState.value = event.ticker

            is Event.Halt -> haltedState.value = event.halted

            Event.Stop -> Unit

            Event.Retry -> onRetry()
        }
    }

    private suspend fun onRetry() {
        if (current != null) {
            if (candleState.value.isEmpty()) startSession()
            return
        }
        retryAt = null
        reconcile()
    }

    /** Applies the gate (spec §7.5): suspend, keep, or connect. */
    private suspend fun reconcile() {
        val g = gate ?: return
        val now = elapsed.elapsedMillis()
        when {
            g.block != null -> suspendStream(g.block.reason, cancel = true)

            !g.validated -> suspendStream(SuspendReason.OFFLINE, cancel = true)

            !g.foreground -> onBackground(now)

            else -> {
                backgroundSince = null
                val waitUntil = retryAt
                if (current == null && (waitUntil == null || now >= waitUntil)) {
                    retryAt = null
                    connect(g, now)
                }
            }
        }
    }

    private fun onBackground(now: Long) {
        if (current == null) {
            suspendStream(SuspendReason.BACKGROUND, cancel = false)
            return
        }
        val since = backgroundSince ?: now.also { backgroundSince = it }
        if (now - since >= config.backgroundGraceMs) suspendStream(SuspendReason.BACKGROUND, cancel = false)
    }

    private fun suspendStream(reason: SuspendReason, cancel: Boolean) {
        closeAll(cancel)
        stream.value = StreamState.Suspended(reason)
    }

    private suspend fun connect(g: Event.Gate, now: Long) {
        if (!g.open) {
            stream.value = StreamState.Suspended(rateLimitReason())
            return
        }
        when (val admission = gateway.admitWebSocket()) {
            is WsAdmission.Allowed -> {
                current = open(admission, now).also { it.renewAt = now + config.renewalMs }
                stream.value = StreamState.Connecting
                if (sessionNeeded) startSession()
            }

            is WsAdmission.RateLimited -> stream.value = StreamState.Suspended(admission.reason)

            is WsAdmission.Blocked -> stream.value = StreamState.Suspended(admission.restriction.reason)

            is WsAdmission.BudgetExhausted -> {
                retryAt = admission.retryAtElapsed
                stream.value = StreamState.Reconnecting(lastAttempt ?: 0, admission.retryAtElapsed)
            }
        }
    }

    private fun open(admission: WsAdmission.Allowed, now: Long): Socket {
        val gen = ++nextGen
        val listener = object : SocketListener {
            override fun onOpen() = Unit

            override fun onMessage(text: String) {
                events.trySend(Event.Message(gen, text))
            }

            override fun onClosed(failure: TransportFailure?, httpStatus: Int?, retryAfter: String?) {
                events.trySend(Event.Closed(gen, failure, httpStatus, retryAfter))
            }
        }
        return Socket(gen, admission.host, sockets.open(admission.url, listener), now)
    }

    private fun socketOf(gen: Int): Socket? = current?.takeIf { it.gen == gen } ?: pending?.takeIf { it.gen == gen }

    private suspend fun onMessage(event: Event.Message) {
        val socket = socketOf(event.gen) ?: return
        val now = elapsed.elapsedMillis()
        if (!apply(BinanceParsers.parseStreamMessage(event.text), socket, now)) return
        socket.lastValidAt = now
        when {
            socket === pending -> promote(socket, now)

            socket.liveSince == null -> {
                socket.liveSince = now
                stream.value = StreamState.Live
            }
        }
        if (socket === current && now >= socket.renewAt && pending == null) startRenewal(socket, now)
    }

    /**
     * Applies one frame. Returns true if it was a well-formed frame of ours, which proves the socket
     * is alive even when the content is a duplicate or out of order (spec §7.5 watchdogs).
     */
    private fun apply(message: StreamMessage, socket: Socket, now: Long): Boolean {
        when (message) {
            is StreamMessage.AggTrade -> {
                if (socket.firstQuoteAt == null) socket.firstQuoteAt = now
                acceptTrade(message, now)
            }

            is StreamMessage.Kline -> acceptKline(message.candle)

            is StreamMessage.Ticker -> tickerState.value = message.ticker

            StreamMessage.ServerShutdown -> if (socket === current) socket.renewAt = now

            is StreamMessage.Dropped -> drop()
        }
        return message !is StreamMessage.Dropped
    }

    /** Duplicate or older aggregate ids are dropped; the quote only moves forward (spec §7.5). */
    private fun acceptTrade(trade: StreamMessage.AggTrade, now: Long) {
        val last = lastAggTradeId
        if (last != null && trade.aggTradeId <= last) {
            drop()
            return
        }
        lastAggTradeId = trade.aggTradeId
        quoteState.value = Quote(trade.price, trade.aggTradeId, trade.tradeTime, now)
        staleState.value = false
    }

    private fun acceptKline(candle: Candle) {
        val last = candleState.value.lastOrNull()
        if (last != null && candle.openTime < last.openTime) {
            drop()
            return
        }
        candleState.value = CandleReducer.apply(candleState.value, candle, config.maxCandles)
        if (candle.closed) scope.launch(dispatcher) { candleCache.save(CandleInterval.ONE_MINUTE, listOf(candle)) }
    }

    private fun drop() {
        dropped.value += 1
    }

    /** The renewal socket delivered: switch to it, then close the old one (spec §7.5). */
    private fun promote(socket: Socket, now: Long) {
        current?.handle?.close()
        socket.liveSince = now
        socket.renewAt = now + config.renewalMs
        current = socket
        pending = null
        renewalFailures = 0
        stream.value = StreamState.Live
    }

    private suspend fun startRenewal(socket: Socket, now: Long) {
        when (val admission = gateway.admitWebSocket()) {
            is WsAdmission.Allowed -> pending = open(admission, now)
            is WsAdmission.BudgetExhausted -> socket.renewAt = admission.retryAtElapsed
            else -> socket.renewAt = now + backoff.delayMs(renewalFailures++)
        }
    }

    private suspend fun onClosed(event: Event.Closed) {
        val socket = socketOf(event.gen) ?: return
        val blocked = if (event.failure != null || event.status != null) {
            gateway.onWebSocketFailure(socket.host, event.failure, event.status, event.retryAfter)
        } else {
            null
        }
        when {
            // A failed renewal keeps the old socket and tries again later.
            socket === pending -> abandonRenewal(socket, elapsed.elapsedMillis())

            blocked != null -> {
                current = null
                stream.value = StreamState.Suspended(blocked)
            }

            else -> {
                current = null
                scheduleReconnect(socket)
            }
        }
    }

    private fun abandonRenewal(socket: Socket, now: Long) {
        socket.handle.cancel()
        pending = null
        current?.let { it.renewAt = now + backoff.delayMs(renewalFailures++) }
    }

    /** A dead or silent socket: drop it and reconnect with backoff. */
    private suspend fun fail(socket: Socket) {
        socket.handle.cancel()
        current = null
        scheduleReconnect(socket)
    }

    private suspend fun scheduleReconnect(socket: Socket) {
        val now = elapsed.elapsedMillis()
        sessionNeeded = true
        val liveFor = socket.liveSince?.let { now - it }
        val attempt = lastAttempt?.let { backoff.nextAttempt(it, liveFor) } ?: 0
        lastAttempt = attempt
        val at = now + backoff.delayMs(attempt)
        retryAt = at
        stream.value = StreamState.Reconnecting(attempt, at)
        reconcile()
    }

    private suspend fun onTick() {
        val now = elapsed.elapsedMillis()
        val waitUntil = retryAt
        if ((waitUntil != null && now >= waitUntil) || backgroundSince != null) reconcile()
        current?.let { checkWatchdogs(it, now) }
        pending?.let { if (now - it.openedAt >= config.firstQuoteMs) abandonRenewal(it, now) }
        val held = quoteState.value
        if (held != null && !staleState.value && now - held.receivedElapsed >= config.staleMs) staleState.value = true
    }

    /** First quote, stall and planned renewal for the current socket (spec §7.5, monotonic clock). */
    private suspend fun checkWatchdogs(socket: Socket, now: Long) {
        when {
            now >= watchdogDeadline(socket) -> fail(socket)
            now >= socket.renewAt && pending == null -> startRenewal(socket, now)
        }
    }

    /** Until the first quote: the first-quote timeout. Afterwards: the stall timeout since the last valid frame. */
    private fun watchdogDeadline(socket: Socket): Long =
        if (socket.firstQuoteAt == null) socket.openedAt + config.firstQuoteMs else socket.lastValidAt + config.stallMs

    private fun nextDeadline(): Long? = listOfNotNull(
        retryAt,
        backgroundSince?.plus(config.backgroundGraceMs),
        current?.let { watchdogDeadline(it) },
        current?.takeIf { pending == null }?.renewAt,
        pending?.let { it.openedAt + config.firstQuoteMs },
        quoteState.value?.takeIf { !staleState.value }?.let { it.receivedElapsed + config.staleMs },
    ).minOrNull()

    /** One timer for the earliest deadline. It is only moved earlier; firing early just re-arms it. */
    private fun armTimer() {
        val next = nextDeadline()
        val armedAt = timerAt
        if (next == null) {
            timerJob?.cancel()
            timerJob = null
            timerAt = null
            return
        }
        if (timerJob?.isActive == true && armedAt != null && armedAt <= next) return
        timerJob?.cancel()
        timerAt = next
        timerJob = scope.launch(dispatcher) {
            delay(next - elapsed.elapsedMillis())
            events.send(Event.Tick)
        }
    }

    private fun closeAll(cancel: Boolean) {
        listOfNotNull(current, pending).forEach { if (cancel) it.handle.cancel() else it.handle.close() }
        current = null
        pending = null
        retryAt = null
        backgroundSince = null
        sessionNeeded = true
    }

    /**
     * REST work for a new market session, in parallel with the socket (spec §7.5, §7.6): clock sync
     * when due, candle history or gap backfill, the first 24 h ticker and the symbol status.
     */
    private fun startSession() {
        sessionNeeded = false
        val existing = candleState.value
        scope.launch(dispatcher) {
            if (serverClock.needsSync()) rest.syncServerTime()
            loadHistory(existing)?.let { events.send(it) }
            if (tickerState.value == null) {
                (rest.ticker24h() as? BinanceResult.Success)?.let { events.send(Event.TickerLoaded(it.value)) }
            }
            (rest.exchangeInfo() as? BinanceResult.Success)?.let { events.send(Event.Halt(!it.value.trading)) }
        }
    }

    private suspend fun loadHistory(existing: List<Candle>): Event.History? {
        val plan = historyPlan(existing, serverClock.nowMillis()) ?: return null
        val result = rest.klines(CandleInterval.ONE_MINUTE, plan.limit, plan.startTime)
        val candles = (result as? BinanceResult.Success)?.value?.takeIf { it.isNotEmpty() }
        return candles?.let { Event.History(it, plan.replace) }
    }

    private data class HistoryPlan(val limit: Int, val startTime: Long?, val replace: Boolean)

    /**
     * Nothing cached: the latest page. A gap of more than one interval: backfill from the last open
     * time (spec §7.5). A gap longer than one REST page: reload the latest page instead of leaving a hole.
     */
    private fun historyPlan(existing: List<Candle>, now: Long): HistoryPlan? {
        val interval = CandleInterval.ONE_MINUTE
        val start = CandleReducer.backfillStartTime(existing, now, interval)
        return when {
            existing.isEmpty() -> HistoryPlan(config.initialCandles, null, replace = false)

            start == null -> null

            (now - start) / interval.millis >= BinanceRequest.MAX_KLINES_LIMIT ->
                HistoryPlan(config.initialCandles, null, replace = true)

            else -> HistoryPlan(BinanceRequest.MAX_KLINES_LIMIT, start, replace = false)
        }
    }

    private fun onHistory(event: Event.History) {
        val base = if (event.replace) {
            candleState.value.filter { it.openTime >= event.candles.first().openTime }
        } else {
            candleState.value
        }
        candleState.value = CandleReducer.merge(base, event.candles, config.maxCandles)
        scope.launch(dispatcher) { candleCache.save(CandleInterval.ONE_MINUTE, event.candles) }
    }

    private fun rateLimitReason(): SuspendReason = when (val state = gateway.rateLimit.value) {
        is RateLimitState.Banned -> SuspendReason.BANNED
        is RateLimitState.ProbeRequired -> if (state.banned) SuspendReason.BANNED else SuspendReason.RATE_LIMITED
        else -> SuspendReason.RATE_LIMITED
    }
}
