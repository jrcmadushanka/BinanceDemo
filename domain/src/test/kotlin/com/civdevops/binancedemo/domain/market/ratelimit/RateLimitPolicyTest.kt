package com.civdevops.binancedemo.domain.market.ratelimit

import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitPolicy.Admission
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState.Banned
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState.CoolingDown
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState.Open
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState.ProbeRequired
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RateLimitPolicyTest {

    private val elapsed = 5_000_000L
    private val wall = 1_764_500_000_000L

    private fun cooling(seconds: Long) = CoolingDown(
        untilElapsed = elapsed + seconds * 1_000,
        untilWall = wall + seconds * 1_000,
        durationMs = seconds * 1_000,
    )

    private fun banned(seconds: Long) = Banned(
        untilElapsed = elapsed + seconds * 1_000,
        untilWall = wall + seconds * 1_000,
        durationMs = seconds * 1_000,
    )

    // --- Retry-After parsing ---

    @Test
    fun retryAfter_parsesWholeSeconds() {
        assertEquals(120L, RateLimitPolicy.parseRetryAfterSeconds("120"))
        assertEquals(30L, RateLimitPolicy.parseRetryAfterSeconds(" 30 "))
    }

    @Test
    fun retryAfter_missingOrGarbage_isNull() {
        val headers = listOf(null, "", "   ", "abc", "-5", "0", "1.5", "Wed, 21 Oct 2026 07:28:00 GMT", "9".repeat(20))
        headers.forEach {
            assertNull("header '$it'", RateLimitPolicy.parseRetryAfterSeconds(it))
        }
    }

    // --- 429 / 418 ---

    @Test
    fun http429_coolsDownForRetryAfter() {
        assertEquals(cooling(120), RateLimitPolicy.onRateLimited(Open, 429, "120", elapsed, wall))
    }

    @Test
    fun http429_withoutRetryAfter_usesThe60sFallback() {
        assertEquals(cooling(60), RateLimitPolicy.onRateLimited(Open, 429, null, elapsed, wall))
        assertEquals(cooling(60), RateLimitPolicy.onRateLimited(Open, 429, "garbage", elapsed, wall))
    }

    @Test
    fun http418_isBanned_withThe3hFallback() {
        assertEquals(banned(10_800), RateLimitPolicy.onRateLimited(Open, 418, null, elapsed, wall))
        assertEquals(banned(600), RateLimitPolicy.onRateLimited(Open, 418, "600", elapsed, wall))
    }

    @Test(expected = IllegalArgumentException::class)
    fun onRateLimited_rejectsOtherStatusCodes() {
        RateLimitPolicy.onRateLimited(Open, 500, null, elapsed, wall)
    }

    @Test
    fun aShorterRetryAfter_neverShortensTheCooldown() {
        val current = cooling(120)
        assertEquals(current, RateLimitPolicy.onRateLimited(current, 429, "10", elapsed, wall))
    }

    @Test
    fun aLongerRetryAfter_extendsTheCooldown() {
        assertEquals(cooling(300), RateLimitPolicy.onRateLimited(cooling(120), 429, "300", elapsed, wall))
    }

    @Test
    fun a418DuringA429Cooldown_escalatesToBanned_keepingTheLaterDeadline() {
        assertEquals(banned(120), RateLimitPolicy.onRateLimited(cooling(120), 418, "30", elapsed, wall))
    }

    @Test
    fun a429DuringABan_staysBanned() {
        assertEquals(banned(10_800), RateLimitPolicy.onRateLimited(banned(10_800), 429, "60", elapsed, wall))
    }

    // --- Admission ---

    @Test
    fun open_admitsEverything() {
        RequestKind.entries.forEach {
            assertEquals(RateLimitPolicy.Decision(Admission.Allowed, Open), RateLimitPolicy.admit(Open, it, elapsed))
        }
    }

    @Test
    fun duringACooldown_everythingIsRejected_includingProbesAndNewSockets() {
        val state = cooling(120)
        RequestKind.entries.forEach {
            val decision = RateLimitPolicy.admit(state, it, elapsed + 119_999)
            assertEquals("kind $it", RateLimitPolicy.Decision(Admission.Rejected(wall + 120_000), state), decision)
        }
    }

    @Test
    fun afterTheCooldown_exactlyOneProbeIsAllowed() {
        val state = cooling(120)
        val afterExpiry = elapsed + 120_000

        val first = RateLimitPolicy.admit(state, RequestKind.PROBE, afterExpiry)
        assertEquals(Admission.AllowedAsProbe, first.admission)
        assertEquals(ProbeRequired(durationMs = 120_000, banned = false, probeInFlight = true), first.state)

        val second = RateLimitPolicy.admit(first.state, RequestKind.PROBE, afterExpiry)
        assertEquals(RateLimitPolicy.Decision(Admission.Rejected(null), first.state), second)
    }

    @Test
    fun afterTheCooldown_nonProbeRequestsWaitForTheProbe() {
        val state = cooling(120)
        listOf(RequestKind.ESSENTIAL, RequestKind.NON_ESSENTIAL, RequestKind.WS_CONNECT).forEach {
            val decision = RateLimitPolicy.admit(state, it, elapsed + 120_000)
            assertEquals(Admission.Rejected(null), decision.admission)
            assertEquals(ProbeRequired(durationMs = 120_000, banned = false, probeInFlight = false), decision.state)
        }
    }

    @Test
    fun probeSuccess_reopens() {
        val inFlight = ProbeRequired(durationMs = 120_000, banned = false, probeInFlight = true)
        assertEquals(Open, RateLimitPolicy.onProbeResult(inFlight, success = true, elapsed, wall))
    }

    @Test
    fun probeFailure_doublesTheCooldown() {
        val inFlight = ProbeRequired(durationMs = 120_000, banned = false, probeInFlight = true)
        assertEquals(cooling(240), RateLimitPolicy.onProbeResult(inFlight, success = false, elapsed, wall))
        val bannedProbe = ProbeRequired(durationMs = 600_000, banned = true, probeInFlight = true)
        assertEquals(banned(1_200), RateLimitPolicy.onProbeResult(bannedProbe, success = false, elapsed, wall))
    }

    @Test
    fun probeFailure_doublingIsCappedAtOneDay() {
        val inFlight = ProbeRequired(durationMs = 20 * 3_600_000L, banned = true, probeInFlight = true)
        assertEquals(banned(86_400), RateLimitPolicy.onProbeResult(inFlight, success = false, elapsed, wall))
    }

    @Test
    fun aRateLimitedProbe_usesTheLongerOfRetryAfterAndDouble() {
        val inFlight = ProbeRequired(durationMs = 120_000, banned = false, probeInFlight = true)
        assertEquals(cooling(240), RateLimitPolicy.onRateLimited(inFlight, 429, "30", elapsed, wall))
        assertEquals(cooling(900), RateLimitPolicy.onRateLimited(inFlight, 429, "900", elapsed, wall))
    }

    @Test
    fun probeResult_outsideAProbe_changesNothing() {
        assertEquals(Open, RateLimitPolicy.onProbeResult(Open, success = false, elapsed, wall))
        assertEquals(cooling(60), RateLimitPolicy.onProbeResult(cooling(60), success = true, elapsed, wall))
    }

    @Test
    fun aStrayProbeResult_whenNoProbeWasSent_cannotReopen() {
        val waiting = ProbeRequired(durationMs = 120_000, banned = false, probeInFlight = false)
        assertEquals(waiting, RateLimitPolicy.onProbeResult(waiting, success = true, elapsed, wall))
        assertEquals(waiting, RateLimitPolicy.onProbeResult(waiting, success = false, elapsed, wall))
    }

    // --- Persistence across restarts and reboots ---

    @Test
    fun open_isNotPersisted() {
        assertNull(RateLimitPersistence.toPersisted(Open, bootCount = 3))
    }

    @Test
    fun cooldown_roundTripsOnTheSameBoot() {
        val persisted = RateLimitPersistence.toPersisted(cooling(120), bootCount = 3)!!
        assertEquals(cooling(120), RateLimitPersistence.restore(persisted, elapsed, wall, bootCount = 3))
    }

    @Test
    fun sameBoot_wallClockSetBack_theLaterWallDeadlineWins() {
        val persisted = RateLimitPersistence.toPersisted(cooling(120), bootCount = 3)!!
        // 20 s later on the monotonic clock, but the user set the wall clock back one hour:
        // elapsed says 100 s remain, wall says 3,720 s remain. Spec §7.4 takes the later one.
        val restored = RateLimitPersistence.restore(persisted, elapsed + 20_000, wall - 3_600_000, bootCount = 3)
        assertEquals(
            CoolingDown(untilElapsed = elapsed + 20_000 + 3_720_000, untilWall = wall + 120_000, durationMs = 120_000),
            restored,
        )
    }

    @Test
    fun sameBoot_wallClockJumpedForward_theLaterElapsedDeadlineWins() {
        val persisted = RateLimitPersistence.toPersisted(banned(600), bootCount = 3)!!
        // 20 s later on the monotonic clock; the wall clock jumped an hour ahead (wall says expired).
        val nowWall = wall + 20_000 + 3_600_000
        val restored = RateLimitPersistence.restore(persisted, elapsed + 20_000, nowWall, bootCount = 3)
        assertEquals(
            Banned(untilElapsed = elapsed + 600_000, untilWall = nowWall + 580_000, durationMs = 600_000),
            restored,
        )
    }

    @Test
    fun afterAReboot_onlyTheWallDeadlineCounts() {
        val persisted = RateLimitPersistence.toPersisted(cooling(120), bootCount = 3)!!
        // Elapsed time restarted from ~0 after the reboot; 50 s of wall time passed.
        val restored = RateLimitPersistence.restore(persisted, 7_000, nowWall = wall + 50_000, bootCount = 4)
        val expected = CoolingDown(untilElapsed = 7_000 + 70_000, untilWall = wall + 120_000, durationMs = 120_000)
        assertEquals(expected, restored)
    }

    @Test
    fun anExpiredPersistedCooldown_stillRequiresAProbe() {
        val persisted = RateLimitPersistence.toPersisted(banned(600), bootCount = 3)!!
        val restored = RateLimitPersistence.restore(persisted, 1_000, nowWall = wall + 601_000, bootCount = 4)
        assertEquals(ProbeRequired(durationMs = 600_000, banned = true, probeInFlight = false), restored)
    }

    @Test
    fun aPendingProbe_isPersisted_andRestoresWithoutAProbeInFlight() {
        val inFlight = ProbeRequired(120_000, banned = false, probeInFlight = true)
        val persisted = RateLimitPersistence.toPersisted(inFlight, bootCount = 3)!!
        assertEquals(
            ProbeRequired(durationMs = 120_000, banned = false, probeInFlight = false),
            RateLimitPersistence.restore(persisted, elapsed, wall, bootCount = 3),
        )
    }

    @Test
    fun restoringNothing_isOpen() {
        assertEquals(Open, RateLimitPersistence.restore(null, elapsed, wall, bootCount = 1))
    }

    // --- Request weight (X-MBX-USED-WEIGHT-1M) ---

    @Test
    fun weightBelowTheSafetyThreshold_deferNothing() {
        val deferral = RateLimitPolicy.deferUntil(RequestKind.NON_ESSENTIAL, 4_799, weightLimit = 6_000, wall)
        assertNull(deferral)
    }

    @Test
    fun weightAtTheSafetyThreshold_defersNonEssentialCallsToTheNextMinute() {
        val now = 1_764_500_012_345L
        assertEquals(
            1_764_500_040_000L,
            RateLimitPolicy.deferUntil(RequestKind.NON_ESSENTIAL, usedWeight = 4_800, weightLimit = 6_000, now),
        )
    }

    @Test
    fun essentialCallsAndProbes_areNeverDeferredForWeight() {
        listOf(RequestKind.ESSENTIAL, RequestKind.PROBE, RequestKind.WS_CONNECT).forEach {
            assertNull(RateLimitPolicy.deferUntil(it, usedWeight = 5_999, weightLimit = 6_000, nowServerMillis = wall))
        }
    }
}
