package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.data.binance.transport.TransportFailure
import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.StreamState
import com.civdevops.binancedemo.domain.market.SuspendReason
import com.civdevops.binancedemo.domain.market.ratelimit.PersistedCooldown
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.market.stream.BackoffPolicy
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.network.NetworkStatus
import com.civdevops.binancedemo.domain.time.ClockSnapshot
import com.civdevops.binancedemo.domain.time.ClockStore
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.trading.Quote
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §7.5 state machine, watchdogs, renewal and candle reconciliation, on fake sockets and virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class MarketStreamManagerTest {

    private val http = FakeHttp().apply {
        respond(TIME, body = TIME_BODY)
        respond(KLINES, body = klinesBody(NOW - 180_000, NOW - 120_000))
        respond(TICKER, body = TICKER_BODY)
        respond(EXCHANGE_INFO, body = EXCHANGE_INFO_TRADING)
    }
    private val sockets = FakeSockets()
    private val connectivity = FakeConnectivity()
    private val foreground = FakeForeground()
    private val cooldowns = InMemoryCooldownStore()
    private val cache = InMemoryCandleCache()
    private val clockStore = object : ClockStore {
        override suspend fun load(): ClockSnapshot? = null

        override suspend fun save(snapshot: ClockSnapshot) = Unit
    }
    private lateinit var gateway: BinanceGateway

    private fun TestScope.manager(): MarketStreamManager {
        val clock = VirtualClock(testScheduler)
        val serverClock = ServerClock(clock, clock)
        gateway = BinanceGateway(
            backgroundScope, http, BinanceHosts(), connectivity, cooldowns, { 1 }, clock, clock, serverClock, Random(1),
        )
        val rest = BinanceRestApi(gateway, serverClock, clock, clockStore, { 1 })
        return MarketStreamManager(
            scope = backgroundScope,
            dispatcher = StandardTestDispatcher(testScheduler),
            gateway = gateway,
            rest = rest,
            sockets = sockets,
            connectivity = connectivity,
            foreground = foreground,
            candleCache = cache,
            elapsed = clock,
            serverClock = serverClock,
            backoff = BackoffPolicy(random = Random(1)),
        )
    }

    private fun TestScope.started(): MarketStreamManager = manager().also {
        it.start()
        runCurrent()
    }

    private fun TestScope.live(): MarketStreamManager = started().also {
        sockets.last.send(Frames.aggTrade(price = "65000.00", id = 1))
        runCurrent()
    }

    private fun TestScope.send(frame: String) {
        sockets.last.send(frame)
        runCurrent()
    }

    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun start_opensOneCombinedStream_andTheFirstValidMessageMakesItLive() = runTest {
        val manager = started()

        assertEquals(StreamState.Connecting, manager.streamState.value)
        assertEquals(listOf("wss://data-stream.binance.vision$BINANCE_STREAM_PATH"), sockets.opened.map { it.url })

        send(Frames.aggTrade(price = "65210.45", id = 9, time = 77))

        assertEquals(StreamState.Live, manager.streamState.value)
        assertEquals(Quote(Price.parse("65210.45"), 9, 77, VirtualClock.ELAPSED_BASE), manager.quote.value)
        assertFalse(manager.stale.value)
    }

    @Test
    fun start_isIdempotent() = runTest {
        val manager = started()
        manager.start()
        runCurrent()

        assertEquals(1, sockets.opened.size)
    }

    @Test
    fun theFirstSession_syncsTheClock_loadsHistory_tickerAndSymbolStatus() = runTest {
        http.clear(EXCHANGE_INFO)
        http.respond(EXCHANGE_INFO, body = """{"symbols":[{"symbol":"BTCUSDT","status":"HALT"}]}""")
        val manager = started()

        assertEquals(1, http.count(TIME))
        assertTrue(http.requests.any { it.endsWith("/api/v3/klines?symbol=BTCUSDT&interval=1m&limit=200") })
        assertEquals(listOf(NOW - 180_000, NOW - 120_000), manager.candles.value.map { it.openTime })
        assertEquals(manager.candles.value, cache.stored.values.sortedBy { it.openTime })
        assertEquals(decimal("1.00"), manager.ticker.value?.changePercent)
        assertTrue(manager.halted.value)
    }

    @Test
    fun cachedCandles_areShownBeforeTheNetworkAnswers() = runTest {
        val cached = candle(NOW - 60_000, closed = true)
        cache.stored[cached.openTime] = cached
        http.gate = kotlinx.coroutines.CompletableDeferred()
        val manager = started()

        assertEquals(listOf(cached), manager.candles.value)
    }

    @Test
    fun klines_replaceTheSameMinute_appendANewOne_andDropOlderOnes() = runTest {
        val manager = live()
        val last = NOW - 120_000

        send(Frames.kline(openTime = last, close = "100.50"))
        assertEquals(Price.parse("100.50"), manager.candles.value.last().close)
        assertEquals(2, manager.candles.value.size)

        send(Frames.kline(openTime = last + 60_000, close = "101.00", closed = true))
        assertEquals(last + 60_000, manager.candles.value.last().openTime)
        assertTrue("a closed candle is cached", cache.stored[last + 60_000]?.closed == true)

        send(Frames.kline(openTime = last))
        assertEquals(1L, manager.droppedMessages.value)
        assertEquals(3, manager.candles.value.size)
    }

    @Test
    fun duplicateOrOlderTrades_areDropped_andTheQuoteOnlyMovesForward() = runTest {
        val manager = live()

        send(Frames.aggTrade(price = "1.00", id = 1))
        send(Frames.aggTrade(price = "2.00", id = 0))

        assertEquals(Price.parse("65000.00"), manager.quote.value?.price)
        assertEquals(2L, manager.droppedMessages.value)
    }

    @Test
    fun garbageFrames_areCountedAndIgnored_andTheStreamContinues() = runTest {
        val manager = live()

        send("garbage")
        send("""{"stream":"btcusdt@depth","data":{}}""")
        send(Frames.aggTrade(symbol = "ETHUSDT", id = 5))
        send(Frames.aggTrade(price = "66000.00", id = 6))

        assertEquals(3L, manager.droppedMessages.value)
        assertEquals(Price.parse("66000.00"), manager.quote.value?.price)
        assertEquals(StreamState.Live, manager.streamState.value)
    }

    @Test
    fun aClosedSocket_reconnectsWithBackoff_andBackfillsFromTheLastCandle() = runTest {
        val manager = live()
        repeat(7) {
            advance(10_000)
            send(Frames.aggTrade(id = 2L + it))
        }

        sockets.last.end()
        runCurrent()

        val reconnecting = manager.streamState.value as StreamState.Reconnecting
        assertEquals(0, reconnecting.attempt)
        assertEquals(1, sockets.opened.size)

        advance(reconnecting.nextAttemptElapsed - VirtualClock.ELAPSED_BASE - testScheduler.currentTime)

        assertEquals(2, sockets.opened.size)
        assertEquals(StreamState.Connecting, manager.streamState.value)
        val backfill = http.requests.last { it.contains("/klines") }
        assertTrue(backfill, backfill.endsWith("startTime=${NOW - 120_000}&limit=1000"))
    }

    @Test
    fun callbacksFromAnOldSocket_areDropped() = runTest {
        val manager = live()
        val old = sockets.last
        old.end()
        runCurrent()
        advance(2_000)

        old.send(Frames.aggTrade(price = "1.00", id = 50))
        runCurrent()

        assertEquals(Price.parse("65000.00"), manager.quote.value?.price)
        assertEquals(0L, manager.droppedMessages.value)
    }

    @Test
    fun repeatedFailures_backOffFurther_andAStableConnectionResetsTheCount() = runTest {
        val manager = started()
        val attempts = mutableListOf<Int>()
        repeat(3) {
            sockets.last.end(TransportFailure.Io("reset"))
            runCurrent()
            val state = manager.streamState.value as StreamState.Reconnecting
            attempts += state.attempt
            advance(state.nextAttemptElapsed - VirtualClock.ELAPSED_BASE - testScheduler.currentTime)
        }
        assertEquals(listOf(0, 1, 2), attempts)

        send(Frames.aggTrade(id = 1))
        repeat(4) {
            advance(10_000)
            send(Frames.aggTrade(id = 2L + it))
        }
        sockets.last.end()
        runCurrent()

        assertEquals(0, (manager.streamState.value as StreamState.Reconnecting).attempt)
    }

    @Test
    fun aQuietQuote_becomesStale_andANewTradeClearsIt() = runTest {
        val manager = live()

        advance(4_999)
        assertFalse(manager.stale.value)
        advance(1)
        assertTrue(manager.stale.value)
        assertEquals("the socket may still be live", StreamState.Live, manager.streamState.value)

        send(Frames.aggTrade(id = 2))
        assertFalse(manager.stale.value)
    }

    @Test
    fun aSilentSocket_isDroppedByTheStallWatchdog() = runTest {
        val manager = live()
        val socket = sockets.last

        advance(19_999)
        assertFalse(socket.cancelled)
        advance(1)

        assertTrue(socket.cancelled)
        assertTrue(manager.streamState.value is StreamState.Reconnecting)
    }

    @Test
    fun noFirstQuote_reconnects() = runTest {
        val manager = started()
        send(Frames.ticker())
        assertEquals("live on its first valid message", StreamState.Live, manager.streamState.value)

        advance(10_000)

        assertTrue(sockets.opened.first().cancelled)
        assertTrue(manager.streamState.value is StreamState.Reconnecting)
    }

    @Test
    fun losingTheNetwork_suspendsAtOnce_andItsReturnReconnectsWithABackfill() = runTest {
        val manager = live()
        val first = sockets.last

        connectivity.status.value = NetworkStatus.OFFLINE
        runCurrent()

        assertTrue(first.cancelled)
        assertEquals(StreamState.Suspended(SuspendReason.OFFLINE), manager.streamState.value)

        advance(120_000)
        connectivity.status.value = VALIDATED
        runCurrent()

        assertEquals(2, sockets.opened.size)
        assertTrue(http.requests.last { it.contains("/klines") }.contains("startTime=${NOW - 120_000}"))
    }

    @Test
    fun theBackground_keepsTheSocketForTheGracePeriod_thenSuspends() = runTest {
        val manager = live()
        val socket = sockets.last

        foreground.foreground.value = false
        advance(4_000)
        assertFalse(socket.closed)
        foreground.foreground.value = true
        advance(10_000)
        send(Frames.aggTrade(id = 2))
        assertFalse("a short trip keeps the socket", socket.closed)

        foreground.foreground.value = false
        advance(5_000)

        assertTrue(socket.closed)
        assertEquals(StreamState.Suspended(SuspendReason.BACKGROUND), manager.streamState.value)

        foreground.foreground.value = true
        runCurrent()
        assertEquals(2, sockets.opened.size)
    }

    @Test
    fun aRestoredCooldown_blocksTheFirstConnection_untilTheProbePasses() = runTest {
        cooldowns.stored = PersistedCooldown(
            banned = false,
            untilElapsed = VirtualClock.ELAPSED_BASE + 30_000,
            untilWall = VirtualClock.WALL_BASE + 30_000,
            durationMs = 60_000,
            probeRequired = false,
            bootCount = 1,
        )
        val manager = manager()
        gateway.restore()
        manager.start()
        runCurrent()

        assertEquals(StreamState.Suspended(SuspendReason.RATE_LIMITED), manager.streamState.value)
        assertEquals(0, sockets.opened.size)

        advance(30_000)

        assertEquals(RateLimitState.Open, manager.rateLimit.value)
        assertEquals(1, sockets.opened.size)
    }

    @Test
    fun aRestCooldown_neverClosesAHealthyStream() = runTest {
        http.respond(TICKER, code = 429, headers = mapOf("Retry-After" to "120"))
        val manager = live()
        val socket = sockets.last

        gateway.execute(BinanceRequest.ticker24h())
        runCurrent()

        assertTrue(manager.rateLimit.value is RateLimitState.CoolingDown)
        assertFalse(socket.closed || socket.cancelled)
        assertEquals(StreamState.Live, manager.streamState.value)

        socket.end()
        runCurrent()
        advance(5_000)
        assertEquals(StreamState.Suspended(SuspendReason.RATE_LIMITED), manager.streamState.value)
        assertEquals("no new socket during the cooldown", 1, sockets.opened.size)
    }

    @Test
    fun aRefusedHandshake_429_startsTheCooldown() = runTest {
        val manager = started()

        sockets.last.end(TransportFailure.Io("handshake"), status = 429, retryAfter = "60")
        runCurrent()

        assertEquals(StreamState.Suspended(SuspendReason.RATE_LIMITED), manager.streamState.value)
        assertTrue(manager.rateLimit.value is RateLimitState.CoolingDown)
    }

    @Test
    fun aRegionalBlock_suspendsForTheSession_withoutRetries() = runTest {
        val manager = started()

        sockets.last.end(TransportFailure.Io("handshake"), status = 451)
        runCurrent()
        advance(3_600_000)

        assertEquals(StreamState.Suspended(SuspendReason.RESTRICTED), manager.streamState.value)
        assertEquals(1, sockets.opened.size)
    }

    @Test
    fun aTlsFailure_suspendsWithSecurity() = runTest {
        val manager = started()

        sockets.last.end(TransportFailure.Tls("pinning"))
        runCurrent()

        assertEquals(StreamState.Suspended(SuspendReason.SECURITY), manager.streamState.value)
    }

    @Test
    fun plannedRenewal_opensTheNewSocketFirst_andClosesTheOldOnTheNewOnesFirstMessage() = runTest {
        val manager = live()
        val old = sockets.last
        val renewalMs = StreamConfig().renewalMs
        var id = 2L
        var elapsed = 0L
        while (elapsed + 15_000 < renewalMs) {
            advance(15_000)
            elapsed += 15_000
            send(Frames.aggTrade(id = id++))
        }
        assertEquals(1, sockets.opened.size)

        advance(renewalMs - elapsed)

        assertEquals("the new socket is open", 2, sockets.opened.size)
        assertFalse("the old one is still open", old.closed)
        old.send(Frames.aggTrade(id = id++))
        runCurrent()
        assertFalse(old.closed)

        sockets.last.send(Frames.aggTrade(id = id))
        runCurrent()

        assertTrue(old.closed)
        assertEquals(StreamState.Live, manager.streamState.value)
        assertFalse("no stale gap during the switch", manager.stale.value)
        assertEquals(id, manager.quote.value?.aggTradeId)
    }

    @Test
    fun serverShutdown_renewsAtOnce() = runTest {
        live()
        val old = sockets.last

        send("""{"stream":"!serverShutdown","data":{"e":"serverShutdown","E":1,"T":2}}""")

        assertEquals(2, sockets.opened.size)
        sockets.last.send(Frames.ticker())
        runCurrent()
        assertTrue(old.closed)
    }

    @Test
    fun aRenewalSocketThatNeverDelivers_isAbandoned_andTheOldOneKept() = runTest {
        val manager = live()
        val old = sockets.last
        send("""{"stream":"!serverShutdown","data":{"e":"serverShutdown","E":1,"T":2}}""")
        val renewal = sockets.last

        repeat(10) {
            advance(1_000)
            old.send(Frames.aggTrade(id = 10L + it))
            runCurrent()
        }

        assertTrue(renewal.cancelled)
        assertFalse(old.closed)
        assertEquals(StreamState.Live, manager.streamState.value)
    }

    @Test
    fun aFailedRenewalSocket_keepsTheOldOne() = runTest {
        val manager = live()
        val old = sockets.last
        send("""{"stream":"!serverShutdown","data":{"e":"serverShutdown","E":1,"T":2}}""")

        sockets.last.end(TransportFailure.Io("reset"))
        runCurrent()

        assertFalse(old.closed)
        assertEquals(StreamState.Live, manager.streamState.value)
        old.send(Frames.aggTrade(id = 3))
        runCurrent()
        assertEquals(3L, manager.quote.value?.aggTradeId)
    }

    @Test
    fun aVeryLongGap_reloadsTheLatestPage_insteadOfLeavingAHole() = runTest {
        val manager = live()
        sockets.last.end()
        runCurrent()
        connectivity.status.value = NetworkStatus.OFFLINE
        runCurrent()
        advance(1_100 * 60_000L)
        val fresh = NOW + 1_100 * 60_000L - 60_000
        http.clear(KLINES)
        http.respond(KLINES, body = klinesBody(fresh))
        http.clear(TIME)
        http.respond(TIME, body = """{"serverTime": ${NOW + 1_100 * 60_000L}}""")

        connectivity.status.value = VALIDATED
        runCurrent()

        assertTrue(http.requests.last { it.contains("/klines") }.endsWith("interval=1m&limit=200"))
        assertEquals(listOf(fresh), manager.candles.value.map { it.openTime })
    }

    @Test
    fun aFullAttemptBudget_waitsInReconnecting_untilTheWindowAllowsAnother() = runTest {
        val manager = manager()
        repeat(20) { gateway.admitWebSocket() }

        manager.start()
        runCurrent()

        val retryAt = VirtualClock.ELAPSED_BASE + 300_000
        assertEquals(StreamState.Reconnecting(0, retryAt), manager.streamState.value)
        assertEquals(0, sockets.opened.size)

        advance(300_000)
        assertEquals(1, sockets.opened.size)
    }

    @Test
    fun startingInTheBackground_staysSuspended_untilTheAppIsShown() = runTest {
        foreground.foreground.value = false
        val manager = started()

        assertEquals(StreamState.Suspended(SuspendReason.BACKGROUND), manager.streamState.value)
        assertEquals(0, sockets.opened.size)

        foreground.foreground.value = true
        runCurrent()
        assertEquals(1, sockets.opened.size)
    }

    @Test
    fun aRenewalDuringACooldown_keepsTheOldSocket_andTriesLater() = runTest {
        http.respond(TICKER, code = 429, headers = mapOf("Retry-After" to "120"))
        val manager = live()
        gateway.execute(BinanceRequest.ticker24h())
        runCurrent()

        send("""{"stream":"!serverShutdown","data":{"e":"serverShutdown","E":1,"T":2}}""")

        assertEquals("no new socket while cooling down", 1, sockets.opened.size)
        assertFalse(sockets.last.closed)
        assertEquals(StreamState.Live, manager.streamState.value)

        // After the cooldown and its probe, the postponed renewal goes ahead (its retry backs off, capped at 60 s).
        repeat(20) {
            advance(10_000)
            send(Frames.aggTrade(id = 10L + it))
        }
        assertEquals(RateLimitState.Open, manager.rateLimit.value)
        assertEquals(2, sockets.opened.size)
    }

    @Test
    fun aRenewalWithAFullBudget_waitsForTheWindow() = runTest {
        val manager = live()
        repeat(19) { gateway.admitWebSocket() }

        send("""{"stream":"!serverShutdown","data":{"e":"serverShutdown","E":1,"T":2}}""")

        assertEquals(1, sockets.opened.size)
        assertEquals(StreamState.Live, manager.streamState.value)
    }

    @Test
    fun retry_skipsTheBackoffWait() = runTest {
        val manager = live()
        sockets.last.end()
        runCurrent()
        assertTrue(manager.streamState.value is StreamState.Reconnecting)

        manager.retry()
        runCurrent()

        assertEquals("reconnected without waiting", 2, sockets.opened.size)
    }

    @Test
    fun retry_whileConnected_reloadsMissingHistory() = runTest {
        http.clear(KLINES)
        http.respond(KLINES, body = "[]")
        val manager = live()
        assertTrue(manager.candles.value.isEmpty())
        http.clear(KLINES)
        http.respond(KLINES, body = klinesBody(NOW - 60_000))

        manager.retry()
        runCurrent()

        assertEquals(listOf(NOW - 60_000), manager.candles.value.map { it.openTime })
        assertEquals(1, sockets.opened.size)
    }

    @Test
    fun retry_duringACooldown_opensNothing() = runTest {
        http.respond(TICKER, code = 429, headers = mapOf("Retry-After" to "120"))
        val manager = live()
        gateway.execute(BinanceRequest.ticker24h())
        sockets.last.end()
        runCurrent()

        manager.retry()
        runCurrent()

        assertEquals(StreamState.Suspended(SuspendReason.RATE_LIMITED), manager.streamState.value)
        assertEquals(1, sockets.opened.size)
    }

    @Test
    fun stop_closesTheSocket_andGoesIdle() = runTest {
        val manager = live()

        manager.stop()
        runCurrent()

        assertTrue(sockets.last.closed)
        assertEquals(StreamState.Idle, manager.streamState.value)
    }

    private fun candle(openTime: Long, closed: Boolean) = Candle(
        openTime,
        Price.parse("1.00"),
        Price.parse("1.00"),
        Price.parse("1.00"),
        Price.parse("1.00"),
        decimal("1"),
        openTime + 59_999,
        closed,
    )

    private companion object {
        const val NOW = VirtualClock.WALL_BASE
        const val TIME = "/api/v3/time"
        const val KLINES = "/api/v3/klines"
        const val TICKER = "/api/v3/ticker/24hr"
        const val EXCHANGE_INFO = "/api/v3/exchangeInfo"
    }
}
