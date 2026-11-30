package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.data.binance.transport.TransportFailure
import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.market.SuspendReason
import com.civdevops.binancedemo.domain.market.ratelimit.PersistedCooldown
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.network.NetworkStatus
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §7.4 gateway policy and §11.1 `RateLimitPolicy` wiring, with a scripted transport and virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class BinanceGatewayTest {

    private val http = FakeHttp()
    private val connectivity = FakeConnectivity()
    private val store = InMemoryCooldownStore()
    private val hosts = BinanceHosts()
    private lateinit var clock: VirtualClock

    private fun TestScope.gateway(): BinanceGateway {
        clock = VirtualClock(testScheduler)
        return BinanceGateway(
            scope = backgroundScope,
            http = http,
            hosts = hosts,
            connectivity = connectivity,
            cooldownStore = store,
            bootCounter = { BOOT },
            elapsed = clock,
            wall = clock,
            serverClock = clock,
            random = Random(1),
        )
    }

    private val time = BinanceRequest.time()
    private val ticker = BinanceRequest.ticker24h()
    private val klines = BinanceRequest.klines(CandleInterval.ONE_MINUTE, 200)

    @Test
    fun success_returnsTheBody_andTheTimesAroundTheAttempt() = runTest {
        http.respond(TIME, body = TIME_BODY)
        val gateway = gateway()

        val result = gateway.execute(time)

        val start = VirtualClock.ELAPSED_BASE
        assertEquals(BinanceResult.Success(Received(TIME_BODY, start, start)), result)
        assertEquals(listOf("https://data-api.binance.vision/api/v3/time"), http.requests)
    }

    @Test
    fun http429_coolsDown_rejectsWithoutSending_thenSendsExactlyOneProbe() = runTest {
        http.respond(TICKER, code = 429, headers = mapOf("Retry-After" to "120"))
        http.respond(TIME, body = TIME_BODY)
        val gateway = gateway()

        val first = gateway.execute(ticker)

        val untilWall = VirtualClock.WALL_BASE + 120_000
        assertEquals(BinanceResult.Failure(BinanceError.RateLimited(untilWall)), first)
        assertEquals(
            RateLimitState.CoolingDown(VirtualClock.ELAPSED_BASE + 120_000, untilWall, 120_000),
            gateway.rateLimit.value,
        )
        assertEquals("persisted at once", untilWall, store.stored?.untilWall)

        assertEquals(BinanceResult.Failure(BinanceError.RateLimited(untilWall)), gateway.execute(klines))
        assertEquals(WsAdmission.RateLimited(SuspendReason.RATE_LIMITED), gateway.admitWebSocket())
        assertEquals("nothing else reached the server", 1, http.requests.size)

        advanceTimeBy(119_999)
        runCurrent()
        assertEquals(0, http.count(TIME))
        advanceTimeBy(1)
        runCurrent()

        assertEquals("exactly one probe", 1, http.count(TIME))
        assertEquals(RateLimitState.Open, gateway.rateLimit.value)
        assertNull("cleared once open", store.stored)
        advanceTimeBy(600_000)
        assertEquals(1, http.count(TIME))
    }

    @Test
    fun http429_withoutAValidRetryAfter_usesTheFallback() = runTest {
        http.respond(TICKER, code = 429, headers = mapOf("Retry-After" to "soon"))
        val gateway = gateway()

        gateway.execute(ticker)

        assertEquals(60_000L, (gateway.rateLimit.value as RateLimitState.CoolingDown).durationMs)
    }

    @Test
    fun aFailedProbe_doublesTheCooldown_andProbesAgainLater() = runTest {
        http.respond(TICKER, code = 429, headers = mapOf("Retry-After" to "10"))
        http.respond(TIME, code = 500)
        http.respond(TIME, body = TIME_BODY)
        val gateway = gateway()
        gateway.execute(ticker)

        advanceTimeBy(10_000)
        runCurrent()

        assertEquals("the probe is never retried", 1, http.count(TIME))
        val doubled = gateway.rateLimit.value as RateLimitState.CoolingDown
        assertEquals(20_000L, doubled.durationMs)

        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(2, http.count(TIME))
        assertEquals(RateLimitState.Open, gateway.rateLimit.value)
    }

    @Test
    fun aProbeThatCannotConnect_isNotRetried_andDoublesTheCooldown() = runTest {
        http.respond(TICKER, code = 429, headers = mapOf("Retry-After" to "10"))
        http.fail(TIME, TransportFailure.Io("reset"))
        val gateway = gateway()
        gateway.execute(ticker)

        advanceTimeBy(10_000)
        runCurrent()

        assertEquals(1, http.count(TIME))
        assertEquals(20_000L, (gateway.rateLimit.value as RateLimitState.CoolingDown).durationMs)
    }

    @Test
    fun aCaptivePortalPage_doesNotPassTheProbe() = runTest {
        http.respond(TICKER, code = 429, headers = mapOf("Retry-After" to "10"))
        http.respond(TIME, body = "<html>Sign in</html>")
        val gateway = gateway()
        gateway.execute(ticker)

        advanceTimeBy(10_000)
        runCurrent()

        assertEquals(20_000L, (gateway.rateLimit.value as RateLimitState.CoolingDown).durationMs)
    }

    @Test
    fun theProbe_waitsForAValidatedNetwork() = runTest {
        http.respond(TICKER, code = 429, headers = mapOf("Retry-After" to "10"))
        http.respond(TIME, body = TIME_BODY)
        val gateway = gateway()
        gateway.execute(ticker)
        connectivity.status.value = NetworkStatus.OFFLINE

        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(0, http.count(TIME))

        connectivity.status.value = VALIDATED
        runCurrent()
        assertEquals(1, http.count(TIME))
        assertEquals(RateLimitState.Open, gateway.rateLimit.value)
    }

    @Test
    fun whileWaitingForTheProbe_otherCallsAreRejectedWithNoDeadline() = runTest {
        http.respond(TICKER, code = 429, headers = mapOf("Retry-After" to "10"))
        http.respond(TIME, body = TIME_BODY)
        val gateway = gateway()
        gateway.execute(ticker)
        http.gate = CompletableDeferred()
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals("the probe is in flight", 1, http.inFlight)

        val result = gateway.execute(klines)

        assertEquals(BinanceResult.Failure(BinanceError.RateLimited(null)), result)
        assertEquals(WsAdmission.RateLimited(SuspendReason.RATE_LIMITED), gateway.admitWebSocket())
        assertEquals(0, http.count(KLINES))
        http.gate!!.complete(Unit)
        runCurrent()
        assertEquals(RateLimitState.Open, gateway.rateLimit.value)
    }

    @Test
    fun http418_bans() = runTest {
        http.respond(TICKER, code = 418, headers = mapOf("Retry-After" to "7200"))
        val gateway = gateway()

        val result = gateway.execute(ticker)

        val untilWall = VirtualClock.WALL_BASE + 7_200_000
        assertEquals(BinanceResult.Failure(BinanceError.Banned(untilWall)), result)
        assertTrue(gateway.rateLimit.value is RateLimitState.Banned)
        assertEquals(true, store.stored?.banned)
        assertEquals(WsAdmission.RateLimited(SuspendReason.BANNED), gateway.admitWebSocket())
        assertEquals(BinanceResult.Failure(BinanceError.Banned(untilWall)), gateway.execute(klines))
    }

    @Test
    fun http403And451_areRestricted_notRetried_noHostSwitch() = runTest {
        http.respond(TICKER, code = 451)
        http.respond(TIME, code = 403)
        val gateway = gateway()

        assertEquals(BinanceResult.Failure(BinanceError.Restricted(451)), gateway.execute(ticker))
        assertEquals(BinanceResult.Failure(BinanceError.Restricted(403)), gateway.execute(time))

        assertEquals(2, http.requests.size)
        assertEquals(BinanceHosts.PRIMARY, gateway.host.value)
        assertEquals(Restriction.REGIONAL, gateway.restriction.value)
        assertEquals(WsAdmission.Blocked(Restriction.REGIONAL), gateway.admitWebSocket())
        assertEquals(RateLimitState.Open, gateway.rateLimit.value)
    }

    @Test
    fun http5xx_retriesTwice_withBackoff_thenFails() = runTest {
        http.respond(KLINES, code = 503)
        val gateway = gateway()

        val result = gateway.execute(klines)

        assertEquals(BinanceResult.Failure(BinanceError.ServerError(503)), result)
        assertEquals(3, http.count(KLINES))
        // 1 s then 2 s, each scaled into [0.5, 1).
        assertTrue("waited ${testScheduler.currentTime} ms", testScheduler.currentTime in 1_500L until 3_000L)
    }

    @Test
    fun aTransientFailure_thenSuccess_returnsTheSuccess() = runTest {
        http.fail(KLINES, TransportFailure.Timeout("read timed out"))
        http.fail(KLINES, TransportFailure.Io("reset"))
        http.respond(KLINES, body = "[]")
        val gateway = gateway()

        val result = gateway.execute(klines)

        assertTrue(result is BinanceResult.Success)
        assertEquals(3, http.count(KLINES))
    }

    @Test
    fun timeoutsOnly_endAsAServerErrorWithoutStatus() = runTest {
        http.fail(KLINES, TransportFailure.Timeout("read timed out"))
        val gateway = gateway()

        assertEquals(BinanceResult.Failure(BinanceError.ServerError(null)), gateway.execute(klines))
    }

    @Test
    fun http400And404_areClientErrors_withoutRetry() = runTest {
        http.respond(KLINES, code = 400)
        http.respond(TIME, code = 404)
        val gateway = gateway()

        assertEquals(BinanceResult.Failure(BinanceError.ClientError(400)), gateway.execute(klines))
        assertEquals(BinanceResult.Failure(BinanceError.ClientError(404)), gateway.execute(time))
        assertEquals(2, http.requests.size)
    }

    @Test
    fun tlsFailure_isASecurityError_neverRetried_andBlocksTheStream() = runTest {
        http.fail(TIME, TransportFailure.Tls("bad certificate"))
        val gateway = gateway()

        assertEquals(BinanceResult.Failure(BinanceError.SecurityError), gateway.execute(time))
        assertEquals(1, http.requests.size)
        assertEquals(BinanceHosts.PRIMARY, gateway.host.value)
        assertEquals(WsAdmission.Blocked(Restriction.SECURITY), gateway.admitWebSocket())
    }

    @Test
    fun connectionRefusedOnThePrimary_switchesToTheSecondary_forTheSession() = runTest {
        http.fail(TIME, TransportFailure.Unreachable("connection refused"))
        http.respond(TIME, body = TIME_BODY)
        val gateway = gateway()

        val result = gateway.execute(time)

        assertTrue(result is BinanceResult.Success)
        assertEquals(
            listOf("https://data-api.binance.vision/api/v3/time", "https://api.binance.com/api/v3/time"),
            http.requests,
        )
        assertEquals(BinanceHosts.SECONDARY, gateway.host.value)
        val ws = gateway.admitWebSocket() as WsAdmission.Allowed
        assertEquals("wss://stream.binance.com:9443$BINANCE_STREAM_PATH", ws.url)
    }

    @Test
    fun http429OnThePrimary_neverSwitchesHosts() = runTest {
        http.respond(TIME, code = 429)
        val gateway = gateway()

        gateway.execute(time)

        assertEquals(BinanceHosts.PRIMARY, gateway.host.value)
    }

    @Test
    fun everyHostUnreachable_isUnreachable() = runTest {
        http.fail(TIME, TransportFailure.Unreachable("dns"))
        val gateway = gateway()

        assertEquals(BinanceResult.Failure(BinanceError.Unreachable), gateway.execute(time))
        assertEquals(2, http.requests.size)
    }

    @Test
    fun noValidatedNetwork_isOffline_withoutARequest_andWithoutAHostSwitch() = runTest {
        connectivity.status.value = VALIDATED.copy(validated = false, captivePortal = true)
        val gateway = gateway()

        assertEquals(BinanceResult.Failure(BinanceError.Offline), gateway.execute(time))
        assertEquals(0, http.requests.size)
    }

    @Test
    fun aConnectFailureAfterTheNetworkDropped_isOffline_notAFailover() = runTest {
        http.fail(TIME, TransportFailure.Unreachable("no route"))
        val gateway = gateway()
        http.gate = CompletableDeferred()
        val call = backgroundScope.async { gateway.execute(time) }
        runCurrent()

        connectivity.status.value = NetworkStatus.OFFLINE
        http.gate!!.complete(Unit)

        assertEquals(BinanceResult.Failure(BinanceError.Offline), call.await())
        assertEquals(BinanceHosts.PRIMARY, gateway.host.value)
    }

    @Test
    fun identicalRequestsInFlight_shareOneResult() = runTest {
        http.respond(TIME, body = TIME_BODY)
        val gateway = gateway()
        http.gate = CompletableDeferred()

        val a = backgroundScope.async { gateway.execute(time) }
        val b = backgroundScope.async { gateway.execute(time) }
        runCurrent()
        http.gate!!.complete(Unit)

        assertEquals(a.await(), b.await())
        assertEquals(1, http.requests.size)

        gateway.execute(time)
        assertEquals("not cached after completion", 2, http.requests.size)
    }

    @Test
    fun concurrency_isLimitedToTwoRequests() = runTest {
        http.respond(TIME, body = TIME_BODY)
        http.respond(TICKER, body = "{}")
        http.respond(KLINES, body = "[]")
        val gateway = gateway()
        http.gate = CompletableDeferred()

        val calls = listOf(time, ticker, klines).map { backgroundScope.async { gateway.execute(it) } }
        runCurrent()
        assertEquals(2, http.inFlight)
        http.gate!!.complete(Unit)
        calls.forEach { it.await() }

        assertEquals(2, http.maxInFlight)
        assertEquals(3, http.requests.size)
    }

    @Test
    fun highUsedWeight_defersNonEssentialCalls_toTheNextMinute_butNotEssentialOnes() = runTest {
        http.respond(TIME, body = TIME_BODY, headers = mapOf("x-mbx-used-weight-1m" to "4800"))
        http.respond(KLINES, body = "[]")
        http.respond(TICKER, body = "{}")
        val gateway = gateway()
        gateway.execute(time)

        gateway.execute(klines)
        assertEquals("essential: sent at once", 0L, testScheduler.currentTime)

        gateway.execute(ticker)
        // WALL_BASE is 40 s before a minute boundary.
        assertEquals(40_000L, testScheduler.currentTime)
    }

    @Test
    fun usedWeightBelowTheThreshold_orARaisedLimit_doesNotDefer() = runTest {
        http.respond(TIME, body = TIME_BODY, headers = mapOf("X-MBX-USED-WEIGHT-1M" to "4799"))
        http.respond(TICKER, body = "{}")
        val gateway = gateway()
        gateway.execute(time)
        gateway.execute(ticker)
        assertEquals(0L, testScheduler.currentTime)

        http.respond(TIME, body = TIME_BODY, headers = mapOf("X-MBX-USED-WEIGHT-1M" to "5000"))
        gateway.setWeightLimit(10_000)
        gateway.execute(time)
        gateway.execute(ticker)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun restore_sameBoot_keepsTheCooldown_andProbesAtTheDeadline() = runTest {
        http.respond(TIME, body = TIME_BODY)
        store.stored = PersistedCooldown(
            banned = false,
            untilElapsed = VirtualClock.ELAPSED_BASE + 30_000,
            untilWall = VirtualClock.WALL_BASE + 30_000,
            durationMs = 60_000,
            probeRequired = false,
            bootCount = BOOT,
        )
        val gateway = gateway()

        gateway.restore()

        assertTrue(gateway.rateLimit.value is RateLimitState.CoolingDown)
        advanceTimeBy(29_999)
        runCurrent()
        assertEquals(0, http.count(TIME))
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, http.count(TIME))
        assertEquals(RateLimitState.Open, gateway.rateLimit.value)
    }

    @Test
    fun restore_ofAPendingProbe_probesStraightAway() = runTest {
        http.respond(TIME, body = TIME_BODY)
        store.stored = PersistedCooldown(true, 0, 0, 60_000, probeRequired = true, bootCount = BOOT)
        val gateway = gateway()

        gateway.restore()
        runCurrent()

        assertEquals(1, http.count(TIME))
        assertEquals(RateLimitState.Open, gateway.rateLimit.value)
    }

    @Test
    fun restore_withNothingSaved_staysOpen_andSendsNothing() = runTest {
        val gateway = gateway()

        gateway.restore()
        runCurrent()

        assertEquals(RateLimitState.Open, gateway.rateLimit.value)
        assertEquals(0, http.requests.size)
    }

    @Test
    fun webSocketAttempts_areBudgeted() = runTest {
        val gateway = gateway()

        repeat(20) { assertTrue(gateway.admitWebSocket() is WsAdmission.Allowed) }

        assertEquals(WsAdmission.BudgetExhausted(VirtualClock.ELAPSED_BASE + 300_000), gateway.admitWebSocket())
    }

    @Test
    fun aRefusedHandshake_isReportedLikeARestResponse() = runTest {
        http.respond(TIME, body = TIME_BODY)
        val gateway = gateway()
        val host = BinanceHosts.PRIMARY

        assertNull(gateway.onWebSocketFailure(host, TransportFailure.Io("reset"), null, null))
        assertEquals(SuspendReason.RATE_LIMITED, gateway.onWebSocketFailure(host, null, 429, "30"))
        assertEquals(30_000L, (gateway.rateLimit.value as RateLimitState.CoolingDown).durationMs)
        assertEquals(SuspendReason.BANNED, gateway.onWebSocketFailure(host, null, 418, null))
        assertEquals(BinanceHosts.PRIMARY, gateway.host.value)
    }

    @Test
    fun aRefusedHandshake_451_403_orTls_blocksForTheSession() = runTest {
        val gateway = gateway()
        val host = BinanceHosts.PRIMARY

        assertEquals(SuspendReason.RESTRICTED, gateway.onWebSocketFailure(host, null, 451, null))
        assertEquals(SuspendReason.RESTRICTED, gateway.onWebSocketFailure(host, null, 403, null))
        assertEquals(SuspendReason.SECURITY, gateway.onWebSocketFailure(host, TransportFailure.Tls("x"), null, null))
        assertEquals("the first block stays", Restriction.REGIONAL, gateway.restriction.value)
    }

    @Test
    fun anUnreachableSocketHost_failsOver_onlyWhenTheNetworkIsValidated() = runTest {
        val gateway = gateway()
        connectivity.status.value = NetworkStatus.OFFLINE

        gateway.onWebSocketFailure(BinanceHosts.PRIMARY, TransportFailure.Unreachable("dns"), null, null)
        assertEquals(BinanceHosts.PRIMARY, gateway.host.value)

        connectivity.status.value = VALIDATED
        gateway.onWebSocketFailure(BinanceHosts.PRIMARY, TransportFailure.Unreachable("dns"), null, null)
        assertEquals(BinanceHosts.SECONDARY, gateway.host.value)
    }

    private companion object {
        const val BOOT = 7
        const val TIME = "/api/v3/time"
        const val TICKER = "/api/v3/ticker/24hr"
        const val KLINES = "/api/v3/klines"
    }
}
