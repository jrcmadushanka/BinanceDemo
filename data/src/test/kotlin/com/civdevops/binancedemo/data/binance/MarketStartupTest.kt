package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.domain.market.StreamState
import com.civdevops.binancedemo.domain.market.SuspendReason
import com.civdevops.binancedemo.domain.market.ratelimit.PersistedCooldown
import com.civdevops.binancedemo.domain.time.ClockSnapshot
import com.civdevops.binancedemo.domain.time.ClockStore
import com.civdevops.binancedemo.domain.time.ServerClock
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MarketStartupTest {

    private val http = FakeHttp().apply {
        respond("/api/v3/time", body = """{"serverTime": 1764500009000}""")
        respond("/api/v3/klines", body = "[]")
        respond("/api/v3/ticker/24hr", body = TICKER_BODY)
        respond("/api/v3/exchangeInfo", body = EXCHANGE_INFO_TRADING)
    }
    private val sockets = FakeSockets()
    private val clockStore = object : ClockStore {
        var stored: ClockSnapshot? = null

        override suspend fun load(): ClockSnapshot? = stored

        override suspend fun save(snapshot: ClockSnapshot) {
            stored = snapshot
        }
    }

    @Test
    fun start_restoresTheClockAndTheCooldown_beforeAnythingIsSent() = runTest {
        val clock = VirtualClock(testScheduler)
        val serverClock = ServerClock(clock, clock)
        clockStore.stored = ClockSnapshot(1_764_500_002_000, VirtualClock.ELAPSED_BASE, 2_000, BOOT)
        val cooldowns = InMemoryCooldownStore(
            PersistedCooldown(
                false,
                VirtualClock.ELAPSED_BASE + 60_000,
                VirtualClock.WALL_BASE + 60_000,
                60_000,
                false,
                BOOT,
            ),
        )
        val connectivity = FakeConnectivity()
        val gateway = BinanceGateway(
            backgroundScope, http, BinanceHosts(), connectivity, cooldowns, {
                BOOT
            }, clock, clock, serverClock, Random(1),
        )
        val rest = BinanceRestApi(gateway, serverClock, clock, clockStore, { BOOT })
        val stream = MarketStreamManager(
            backgroundScope, StandardTestDispatcher(testScheduler), gateway, rest, sockets, connectivity,
            FakeForeground(), InMemoryCandleCache(), clock, serverClock,
        )
        val startup = MarketStartup(backgroundScope, gateway, rest, stream)

        startup.start()
        runCurrent()

        assertEquals("restored sync", 2_000L, serverClock.offsetMs)
        assertEquals(StreamState.Suspended(SuspendReason.RATE_LIMITED), stream.streamState.value)
        assertEquals(0, sockets.opened.size)
        assertEquals(0, http.requests.size)

        startup.onDeviceTimeChanged()
        runCurrent()
        assertEquals("the cooldown also holds the resync", 0, http.requests.size)
        assertTrue(serverClock.needsSync())

        advanceTimeBy(60_000)
        runCurrent()

        assertEquals("the probe, then the session sync", 2, http.count("/api/v3/time"))
        assertEquals(1, sockets.opened.size)
        assertEquals("the new sync wins", 1_764_500_009_000L, serverClock.now().millis)
    }

    @Test
    fun aTimeChange_whileOpen_resyncsAtOnce() = runTest {
        val clock = VirtualClock(testScheduler)
        val serverClock = ServerClock(clock, clock)
        val gateway = BinanceGateway(
            backgroundScope, http, BinanceHosts(), FakeConnectivity(), InMemoryCooldownStore(), { BOOT }, clock, clock,
            serverClock, Random(1),
        )
        val rest = BinanceRestApi(gateway, serverClock, clock, clockStore, { BOOT })
        val stream = MarketStreamManager(
            backgroundScope, StandardTestDispatcher(testScheduler), gateway, rest, sockets, FakeConnectivity(),
            FakeForeground(false), InMemoryCandleCache(), clock, serverClock,
        )
        val startup = MarketStartup(backgroundScope, gateway, rest, stream)

        startup.onDeviceTimeChanged()
        runCurrent()

        assertEquals(1, http.count("/api/v3/time"))
        assertEquals(9_000L, serverClock.offsetMs)
        assertEquals(9_000L, clockStore.stored?.offsetMs)
    }

    private companion object {
        const val BOOT = 4
    }
}
