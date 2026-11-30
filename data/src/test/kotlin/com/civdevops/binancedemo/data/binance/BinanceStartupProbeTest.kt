package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.domain.startup.ProbeResult
import com.civdevops.binancedemo.domain.time.ClockSnapshot
import com.civdevops.binancedemo.domain.time.ClockStore
import com.civdevops.binancedemo.domain.time.ServerClock
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Spec §6.1 probe classification. */
@OptIn(ExperimentalCoroutinesApi::class)
class BinanceStartupProbeTest {

    @Test
    fun everyGatewayError_hasItsWarning() {
        val expected = mapOf(
            BinanceError.RateLimited(5) to ProbeResult.RateLimited(5),
            BinanceError.Banned(null) to ProbeResult.RateLimited(null),
            BinanceError.Restricted(451) to ProbeResult.Restricted,
            BinanceError.Restricted(403) to ProbeResult.Restricted,
            BinanceError.SecurityError to ProbeResult.TlsFailure,
            BinanceError.Offline to ProbeResult.NoInternet,
            BinanceError.Unreachable to ProbeResult.Unreachable,
            BinanceError.InvalidResponse to ProbeResult.Unreachable,
            BinanceError.ClientError(404) to ProbeResult.Unreachable,
            BinanceError.ServerError(503) to ProbeResult.Unreachable,
        )

        expected.forEach { (error, result) ->
            assertEquals(error.toString(), result, BinanceStartupProbe.classify(error))
        }
    }

    @Test
    fun theProbe_isOneTimeRequest_thatSyncsTheClock() = runTest {
        val http = FakeHttp().apply { respond("/api/v3/time", body = TIME_BODY) }
        val clock = VirtualClock(testScheduler)
        val serverClock = ServerClock(clock, clock)
        val gateway = BinanceGateway(
            backgroundScope, http, BinanceHosts(), FakeConnectivity(), InMemoryCooldownStore(), { 1 }, clock, clock,
            serverClock, Random(1),
        )
        val clockStore = object : ClockStore {
            override suspend fun load(): ClockSnapshot? = null

            override suspend fun save(snapshot: ClockSnapshot) = Unit
        }
        val probe = BinanceStartupProbe(BinanceRestApi(gateway, serverClock, clock, clockStore, { 1 }))

        assertEquals(ProbeResult.Ok, probe.probe())
        assertEquals(listOf("https://data-api.binance.vision/api/v3/time"), http.requests)
        assertEquals(true, serverClock.now().synced)

        http.clear("/api/v3/time")
        http.respond("/api/v3/time", code = 451)
        assertEquals(ProbeResult.Restricted, probe.probe())
    }

    @Test
    fun marketStartup_isIdempotent_andAwaitable() = runTest {
        val http = FakeHttp()
        val clock = VirtualClock(testScheduler)
        val serverClock = ServerClock(clock, clock)
        val connectivity = FakeConnectivity()
        val gateway = BinanceGateway(
            backgroundScope, http, BinanceHosts(), connectivity, InMemoryCooldownStore(), { 1 }, clock, clock,
            serverClock, Random(1),
        )
        val clockStore = object : ClockStore {
            var loads = 0

            override suspend fun load(): ClockSnapshot? {
                loads++
                return null
            }

            override suspend fun save(snapshot: ClockSnapshot) = Unit
        }
        val rest = BinanceRestApi(gateway, serverClock, clock, clockStore, { 1 })
        val stream = MarketStreamManager(
            backgroundScope, StandardTestDispatcher(testScheduler), gateway, rest, FakeSockets(), connectivity,
            FakeForeground(false), InMemoryCandleCache(), clock, serverClock,
        )
        val startup = MarketStartup(backgroundScope, gateway, rest, stream)

        startup.start()
        startup.start()
        startup.awaitStarted()
        runCurrent()

        assertEquals("restored once", 1, clockStore.loads)
    }
}
