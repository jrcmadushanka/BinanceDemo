package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.time.ClockSnapshot
import com.civdevops.binancedemo.domain.time.ClockStore
import com.civdevops.binancedemo.domain.time.ServerClock
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BinanceRestApiTest {

    private val http = FakeHttp()
    private val clockStore = object : ClockStore {
        var saved: ClockSnapshot? = null

        override suspend fun load(): ClockSnapshot? = saved

        override suspend fun save(snapshot: ClockSnapshot) {
            saved = snapshot
        }
    }
    private lateinit var serverClock: ServerClock

    private fun TestScope.api(): BinanceRestApi {
        val clock = VirtualClock(testScheduler)
        serverClock = ServerClock(clock, clock)
        val gateway = BinanceGateway(
            backgroundScope, http, BinanceHosts(), FakeConnectivity(), InMemoryCooldownStore(),
            { 3 }, clock, clock, serverClock, Random(1),
        )
        return BinanceRestApi(gateway, serverClock, clock, clockStore, { 3 })
    }

    @Test
    fun syncServerTime_setsTheClock_andSavesTheSync() = runTest {
        http.respond("/api/v3/time", body = """{"serverTime": 1764500005000}""")
        val api = api()

        assertEquals(BinanceResult.Success(1_764_500_005_000), api.syncServerTime())

        assertEquals(5_000L, serverClock.offsetMs)
        assertTrue(serverClock.now().synced)
        assertEquals(ClockSnapshot(1_764_500_005_000, VirtualClock.ELAPSED_BASE, 5_000, 3), clockStore.saved)
    }

    @Test
    fun syncServerTime_withAPortalPage_isInvalid_andLeavesTheClockUnsynced() = runTest {
        http.respond("/api/v3/time", body = "<html>Sign in</html>")
        val api = api()

        assertEquals(BinanceResult.Failure(BinanceError.InvalidResponse), api.syncServerTime())
        assertFalse(serverClock.now().synced)
        assertEquals(null, clockStore.saved)
    }

    @Test
    fun failures_passThrough() = runTest {
        http.respond("/api/v3/ping", code = 451)
        http.respond("/api/v3/ticker/24hr", code = 400)
        http.respond("/api/v3/klines", code = 404)
        http.respond("/api/v3/time", code = 403)
        http.respond("/api/v3/exchangeInfo", code = 400)
        val api = api()

        assertEquals(BinanceResult.Failure(BinanceError.Restricted(451)), api.ping())
        assertEquals(BinanceResult.Failure(BinanceError.ClientError(400)), api.ticker24h())
        assertEquals(BinanceResult.Failure(BinanceError.ClientError(404)), api.klines(CandleInterval.ONE_MINUTE, 5))
        assertEquals(BinanceResult.Failure(BinanceError.Restricted(403)), api.syncServerTime())
        assertEquals(BinanceResult.Failure(BinanceError.ClientError(400)), api.exchangeInfo())
    }

    @Test
    fun ping_andTicker() = runTest {
        http.respond("/api/v3/ping", body = "{}")
        http.respond("/api/v3/ticker/24hr", body = TICKER_BODY)
        val api = api()

        assertEquals(BinanceResult.Success(Unit), api.ping())
        assertTrue(api.ticker24h() is BinanceResult.Success)
    }

    @Test
    fun klines_requestsTheBackfillStart_andClosesCandlesByServerTime() = runTest {
        http.respond(
            "/api/v3/klines",
            body = """[[1764499920000,"1.00","1.00","1.00","1.00","1",1764499979999],
                      [1764499980000,"1.00","1.00","1.00","1.00","1",1764500039999]]""",
        )
        val api = api()

        val result = api.klines(CandleInterval.ONE_MINUTE, 1000, startTime = 1_764_499_920_000)
        val candles = (result as BinanceResult.Success).value

        assertEquals(
            "https://data-api.binance.vision/api/v3/klines" +
                "?symbol=BTCUSDT&interval=1m&startTime=1764499920000&limit=1000",
            http.requests.single(),
        )
        assertEquals(listOf(true, false), candles.map { it.closed })
    }

    @Test
    fun exchangeInfo_isCachedForAnHour_andSetsTheWeightLimit() = runTest {
        http.respond(
            "/api/v3/exchangeInfo",
            body = """{"rateLimits":[
                       {"rateLimitType":"REQUEST_WEIGHT","interval":"MINUTE","intervalNum":1,"limit":10000}],
                       "symbols":[{"symbol":"BTCUSDT","status":"BREAK"}]}""",
        )
        http.respond("/api/v3/ticker/24hr", code = 400, headers = mapOf("X-MBX-USED-WEIGHT-1M" to "6000"))
        val api = api()

        assertEquals(BinanceResult.Success(ExchangeInfo("BREAK", 10_000)), api.exchangeInfo())
        advanceTimeBy(3_599_999)
        api.exchangeInfo()
        assertEquals(1, http.count("/api/v3/exchangeInfo"))

        // 6000 of 10000 is under the 80 % threshold, so a second non-essential call is not deferred.
        api.ticker24h()
        val before = testScheduler.currentTime
        api.ticker24h()
        assertEquals(before, testScheduler.currentTime)

        advanceTimeBy(1)
        api.exchangeInfo()
        assertEquals(2, http.count("/api/v3/exchangeInfo"))
    }
}
