package com.civdevops.binancedemo.data.binance.okhttp

import com.civdevops.binancedemo.data.binance.BinanceAllowlist
import com.civdevops.binancedemo.data.binance.BinanceError
import com.civdevops.binancedemo.data.binance.BinanceGateway
import com.civdevops.binancedemo.data.binance.BinanceHost
import com.civdevops.binancedemo.data.binance.BinanceHosts
import com.civdevops.binancedemo.data.binance.BinanceRequest
import com.civdevops.binancedemo.data.binance.BinanceRestApi
import com.civdevops.binancedemo.data.binance.BinanceResult
import com.civdevops.binancedemo.data.binance.EXCHANGE_INFO_TRADING
import com.civdevops.binancedemo.data.binance.FakeConnectivity
import com.civdevops.binancedemo.data.binance.FakeForeground
import com.civdevops.binancedemo.data.binance.Frames
import com.civdevops.binancedemo.data.binance.InMemoryCandleCache
import com.civdevops.binancedemo.data.binance.InMemoryCooldownStore
import com.civdevops.binancedemo.data.binance.MarketStreamManager
import com.civdevops.binancedemo.data.binance.Restriction
import com.civdevops.binancedemo.data.binance.StreamConfig
import com.civdevops.binancedemo.data.binance.TICKER_BODY
import com.civdevops.binancedemo.data.binance.TIME_BODY
import com.civdevops.binancedemo.data.binance.VirtualClock
import com.civdevops.binancedemo.data.binance.WsAdmission
import com.civdevops.binancedemo.data.binance.klinesBody
import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.market.StreamState
import com.civdevops.binancedemo.domain.market.SuspendReason
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.market.stream.BackoffPolicy
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.testing.InMemoryTradeStore
import com.civdevops.binancedemo.domain.testing.InMemoryValuationRepository
import com.civdevops.binancedemo.domain.testing.testMonitor
import com.civdevops.binancedemo.domain.time.ClockSnapshot
import com.civdevops.binancedemo.domain.time.ClockStore
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.trading.MarketHaltTradingRules
import com.civdevops.binancedemo.domain.trading.OrderRequest
import com.civdevops.binancedemo.domain.trading.OrderResult
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrderUseCase
import com.civdevops.binancedemo.domain.trading.PlaceOrderCommand
import com.civdevops.binancedemo.domain.trading.Wallet
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs the real OkHttp/Retrofit code against MockWebServer. Virtual time drives all the timers
 * (watchdogs, backoff, cooldowns) and real time is only for moving bytes. The test thread runs the
 * scheduler while it waits, so no timer fires unless the test moves time forward.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BinanceNetworkIntegrationTest {

    private val server = FakeBinanceServer().apply { scriptDefaults() }
    private val clients = mutableListOf<OkHttpClient>()

    private class Stack(
        val gateway: BinanceGateway,
        val rest: BinanceRestApi,
        val manager: MarketStreamManager,
        val clock: VirtualClock,
        val serverClock: ServerClock,
    )

    private fun FakeBinanceServer.scriptDefaults() {
        respond(TIME, body = TIME_BODY)
        respond(KLINES, body = klinesBody(NOW - 180_000, NOW - 120_000))
        respond(TICKER, body = TICKER_BODY)
        respond(EXCHANGE_INFO, body = EXCHANGE_INFO_TRADING)
    }

    private fun newClient(builder: OkHttpClient.Builder = BinanceOkHttp.baseBuilder()) = builder.build().also {
        clients +=
            it
    }

    private fun TestScope.stack(
        hosts: BinanceHosts = BinanceHosts(listOf(server.host)),
        config: StreamConfig = StreamConfig(),
        client: OkHttpClient = newClient(),
    ): Stack {
        val clock = VirtualClock(testScheduler)
        val serverClock = ServerClock(clock, clock)
        val clockStore = object : ClockStore {
            override suspend fun load(): ClockSnapshot? = null

            override suspend fun save(snapshot: ClockSnapshot) = Unit
        }
        val gateway = BinanceGateway(
            backgroundScope, RetrofitHttpTransport(client), hosts, FakeConnectivity(), InMemoryCooldownStore(),
            { 1 }, clock, clock, serverClock, Random(1),
        )
        val rest = BinanceRestApi(gateway, serverClock, clock, clockStore, { 1 })
        val manager = MarketStreamManager(
            scope = backgroundScope,
            dispatcher = StandardTestDispatcher(testScheduler),
            gateway = gateway,
            rest = rest,
            sockets = OkHttpWebSocketTransport(client),
            connectivity = FakeConnectivity(),
            foreground = FakeForeground(),
            candleCache = InMemoryCandleCache(),
            elapsed = clock,
            serverClock = serverClock,
            backoff = BackoffPolicy(random = Random(1)),
            config = config,
        )
        return Stack(gateway, rest, manager, clock, serverClock)
    }

    @After
    fun tearDown() {
        server.close()
        clients.forEach {
            it.dispatcher.executorService.shutdownNow()
            it.connectionPool.evictAll()
        }
    }

    /** Runs queued coroutines until [condition] is true, waiting real time for I/O. Never moves virtual time. */
    private fun TestScope.eventually(what: String = "condition", condition: () -> Boolean) {
        val deadline = System.nanoTime() + WAIT_NANOS
        while (true) {
            testScheduler.runCurrent()
            if (condition()) return
            check(System.nanoTime() < deadline) { "$what not met within 5 s" }
            Thread.sleep(2)
        }
    }

    /** Same as [eventually] but also lets virtual time pass in small steps (for retry backoff). */
    private fun <T> TestScope.drive(call: Deferred<T>): T {
        val deadline = System.nanoTime() + WAIT_NANOS
        while (!call.isCompleted) {
            testScheduler.runCurrent()
            if (call.isCompleted) break
            check(System.nanoTime() < deadline) { "call not finished within 5 s" }
            testScheduler.advanceTimeBy(50)
            Thread.sleep(2)
        }
        @Suppress("DEPRECATION")
        return call.getCompleted()
    }

    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun TestScope.liveStack(
        config: StreamConfig = StreamConfig(),
        client: OkHttpClient = newClient(),
    ): Pair<Stack, okhttp3.WebSocket> {
        val stack = stack(config = config, client = client)
        stack.manager.start()
        eventually("history loaded") { stack.manager.candles.value.size == 2 }
        val socket = server.nextSocket()
        socket.send(Frames.aggTrade(price = "65000.00", id = 1))
        eventually("live") { stack.manager.streamState.value == StreamState.Live }
        // Let the session's ticker and exchangeInfo calls finish too. Otherwise a test that scripts
        // a new ticker answer can end up sharing the session's request that's still in flight.
        eventually("session loaded") { stack.manager.ticker.value != null && server.count(EXCHANGE_INFO) >= 1 }
        return stack to socket
    }

    @Test
    fun klinesThenStreamFrames_updateTheQuoteAndTheCandles() = runTest {
        val (stack, socket) = liveStack()
        val manager = stack.manager

        assertTrue(server.requests.any { it.target == "/api/v3/klines?symbol=BTCUSDT&interval=1m&limit=200" })
        assertEquals(
            "/stream?streams=btcusdt@aggTrade/btcusdt@kline_1m/btcusdt@ticker",
            server.requests.last {
                it.url.encodedPath ==
                    "/stream"
            }.target,
        )
        assertEquals(Price.parse("65000.00"), manager.quote.value?.price)

        socket.send(Frames.kline(openTime = NOW - 60_000, close = "100.25"))
        eventually("candle appended") { manager.candles.value.last().openTime == NOW - 60_000 }
        assertEquals(Price.parse("100.25"), manager.candles.value.last().close)
    }

    @Test
    fun aServerClose_reconnects_andBackfillsFromTheLastCandle() = runTest {
        val (stack, socket) = liveStack()

        socket.close(1000, "bye")
        eventually("reconnecting") { stack.manager.streamState.value is StreamState.Reconnecting }
        advance(1_000)

        server.nextSocket()
        eventually("backfill sent") { server.count(KLINES) == 2 }
        val backfill = server.requests.last { it.url.encodedPath == KLINES }
        assertEquals("/api/v3/klines?symbol=BTCUSDT&interval=1m&startTime=${NOW - 120_000}&limit=1000", backfill.target)
    }

    @Test
    fun aSilentSocket_goesStale_thenTheStallWatchdogReconnects() = runTest {
        val (stack, _) = liveStack()

        advance(5_000)
        assertTrue("stale after 5 s", stack.manager.stale.value)
        assertEquals(StreamState.Live, stack.manager.streamState.value)

        advance(15_000)
        assertTrue(stack.manager.streamState.value is StreamState.Reconnecting)
        advance(1_000)
        server.nextSocket()
    }

    @Test
    fun http429_coolsDown_rejectsLocally_keepsTheStream_thenSendsOneProbe() = runTest {
        val (stack, socket) = liveStack()
        server.clear(TICKER)
        server.respond(TICKER, code = 429, headers = mapOf("Retry-After" to "120"))
        val timeBefore = server.count(TIME)

        val first = drive(backgroundScope.async { stack.gateway.execute(BinanceRequest.ticker24h()) })
        val cooling = stack.gateway.rateLimit.value as RateLimitState.CoolingDown
        assertEquals(120_000L, cooling.durationMs)
        assertEquals(BinanceResult.Failure(BinanceError.RateLimited(cooling.untilWall)), first)

        val requestsBefore = server.requests.size
        val next = backgroundScope.async { stack.gateway.execute(BinanceRequest.klines(CandleInterval.ONE_MINUTE, 5)) }
        eventually("rejected") { next.isCompleted }
        assertTrue(drive(next) is BinanceResult.Failure)
        val ws = backgroundScope.async { stack.gateway.admitWebSocket() }
        eventually("ws rejected") { ws.isCompleted }
        assertEquals(WsAdmission.RateLimited(SuspendReason.RATE_LIMITED), drive(ws))
        Thread.sleep(100)
        assertEquals("nothing reached the server", requestsBefore, server.requests.size)

        socket.send(Frames.aggTrade(price = "65100.00", id = 2))
        eventually("the open stream still delivers") { stack.manager.quote.value?.aggTradeId == 2L }

        advance(120_000)
        eventually("probe passed") { stack.gateway.rateLimit.value == RateLimitState.Open }
        Thread.sleep(200)
        runCurrent()
        assertEquals("exactly one probe", timeBefore + 1, server.count(TIME))
    }

    @Test
    fun http418Bans_451IsRestricted_5xxRetriesTwice() = runTest {
        val stack = stack()
        server.clear(EXCHANGE_INFO)
        server.respond(EXCHANGE_INFO, code = 451)
        server.clear(KLINES)
        server.respond(KLINES, code = 503)

        val restricted = drive(backgroundScope.async { stack.gateway.execute(BinanceRequest.exchangeInfo()) })
        assertEquals(BinanceResult.Failure(BinanceError.Restricted(451)), restricted)
        assertEquals(1, server.count(EXCHANGE_INFO))
        assertEquals(Restriction.REGIONAL, stack.gateway.restriction.value)
        assertEquals(server.host, stack.gateway.host.value)

        val serverError = drive(
            backgroundScope.async {
                stack.gateway.execute(
                    BinanceRequest.klines(CandleInterval.ONE_MINUTE, 5),
                )
            },
        )
        assertEquals(BinanceResult.Failure(BinanceError.ServerError(503)), serverError)
        assertEquals("1 + 2 retries", 3, server.count(KLINES))

        server.clear(TICKER)
        server.respond(TICKER, code = 418, headers = mapOf("Retry-After" to "600"))
        val banned = drive(backgroundScope.async { stack.gateway.execute(BinanceRequest.ticker24h()) })
        assertEquals(
            BinanceResult.Failure(BinanceError.Banned(VirtualClock.WALL_BASE + testScheduler.currentTime + 600_000)),
            banned,
        )
        assertTrue(stack.gateway.rateLimit.value is RateLimitState.Banned)
    }

    @Test
    fun aRefusedPrimary_failsOverToTheSecondary() = runTest {
        val deadPort = ServerSocket(0).use { it.localPort }
        val dead = BinanceHost("http://127.0.0.1:$deadPort", "ws://127.0.0.1:$deadPort")
        val stack = stack(hosts = BinanceHosts(listOf(dead, server.host)))

        val result = drive(backgroundScope.async { stack.gateway.execute(BinanceRequest.time()) })

        assertTrue(result is BinanceResult.Success)
        assertEquals(server.host, stack.gateway.host.value)
    }

    @Test
    fun http429OnThePrimary_neverSwitches() = runTest {
        FakeBinanceServer().use { secondary ->
            secondary.scriptDefaults()
            server.clear(TIME)
            server.respond(TIME, code = 429)
            val stack = stack(hosts = BinanceHosts(listOf(server.host, secondary.host)))

            val result = drive(backgroundScope.async { stack.gateway.execute(BinanceRequest.time()) })

            assertTrue(result is BinanceResult.Failure)
            assertEquals(server.host, stack.gateway.host.value)
            assertEquals(0, secondary.requests.size)
        }
    }

    @Test
    fun garbageUnknownAndWrongSymbolFrames_areIgnored_andTheStreamContinues() = runTest {
        val (stack, socket) = liveStack()

        socket.send("garbage")
        socket.send("""{"stream":"btcusdt@depth","data":{"s":"BTCUSDT"}}""")
        socket.send(Frames.aggTrade(symbol = "ETHUSDT", price = "3000.00", id = 7))
        socket.send(Frames.aggTrade(price = "65300.00", id = 8))

        eventually("good frame applied") { stack.manager.quote.value?.aggTradeId == 8L }
        assertEquals(3L, stack.manager.droppedMessages.value)
        assertEquals(Price.parse("65300.00"), stack.manager.quote.value?.price)
        assertEquals(StreamState.Live, stack.manager.streamState.value)
    }

    @Test
    fun renewal_opensTheNewSocketBeforeClosingTheOld_withNoStaleGap() = runTest {
        val (stack, old) = liveStack(config = StreamConfig(renewalMs = 30_000))
        var id = 2L
        repeat(7) {
            advance(4_000)
            old.send(Frames.aggTrade(id = id))
            val expected = id++
            eventually("quote $expected") { stack.manager.quote.value?.aggTradeId == expected }
            assertFalse(stack.manager.stale.value)
        }
        advance(2_000)

        val renewed = server.nextSocket()
        old.send(Frames.aggTrade(id = id))
        val beforeSwitch = id++
        eventually("the old socket still delivers") { stack.manager.quote.value?.aggTradeId == beforeSwitch }

        renewed.send(Frames.aggTrade(id = id))
        val afterSwitch = id
        eventually("switched") { stack.manager.quote.value?.aggTradeId == afterSwitch }
        assertFalse(stack.manager.stale.value)
        assertEquals(StreamState.Live, stack.manager.streamState.value)
        assertEquals(2, server.count("/stream"))
    }

    @Test
    fun placingAnOrder_makesNoNetworkCall() = runTest {
        val orderRunning = AtomicBoolean(false)
        val calls = CopyOnWriteArrayList<String>()
        val guarded = newClient(
            BinanceOkHttp.baseBuilder().addInterceptor { chain ->
                if (orderRunning.get()) {
                    calls += chain.request().url.toString()
                    throw AssertionError("network call on the order path: ${chain.request().url}")
                }
                chain.proceed(chain.request())
            },
        )
        val (stack, _) = liveStack(client = guarded)
        val store = InMemoryTradeStore().apply { putWallet(Wallet("p", Usd.parse("10000.00"), Btc.ZERO, 0)) }
        val placeOrder = PlaceMarketOrderUseCase(
            store,
            InMemoryValuationRepository(),
            MarketHaltTradingRules({ stack.manager.halted.value }),
            stack.serverClock,
            stack.clock,
            store.sealer,
            testMonitor(store.sealer),
        )

        orderRunning.set(true)
        val result =
            placeOrder(PlaceOrderCommand("p", "o-1", OrderRequest.Buy(Usd.parse("1000.00")), stack.manager.quote.value))
        orderRunning.set(false)

        assertTrue(result is OrderResult.Filled)
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun anOffAllowlistHost_isASecurityError_andNothingIsSent() = runTest {
        val stack = stack(client = newClient(BinanceOkHttp.create().newBuilder()))

        val result = drive(backgroundScope.async { stack.gateway.execute(BinanceRequest.time()) })

        assertEquals(BinanceResult.Failure(BinanceError.SecurityError), result)
        assertEquals(0, server.requests.size)
    }

    @Test
    fun theProductionClient_refusesCleartext() = runTest {
        // The test server is on the allowlist, so here it's the TLS only connection spec that
        // blocks it.
        val client = BinanceOkHttp.create(allowlist = BinanceAllowlist(listOf(server.host)))
        val stack = stack(client = newClient(client.newBuilder()))

        val result = drive(backgroundScope.async { stack.gateway.execute(BinanceRequest.time()) })

        assertEquals(BinanceResult.Failure(BinanceError.SecurityError), result)
        assertEquals(0, server.requests.size)
    }

    private companion object {
        const val NOW = VirtualClock.WALL_BASE
        const val TIME = "/api/v3/time"
        const val KLINES = "/api/v3/klines"
        const val TICKER = "/api/v3/ticker/24hr"
        const val EXCHANGE_INFO = "/api/v3/exchangeInfo"
        const val WAIT_NANOS = 5_000_000_000L
    }
}
