package com.civdevops.binancedemo.domain.market.stream

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackoffPolicyTest {

    /** Always returns `from + (until - from) × fraction`, so 0.0 gives the lowest jitter and 1.0 the highest. */
    private class PinnedRandom(private val fraction: Double) : Random() {
        override fun nextBits(bitCount: Int): Int = 0

        override fun nextDouble(from: Double, until: Double): Double = from + (until - from) * fraction
    }

    private fun policy(random: Random) =
        BackoffPolicy(initialDelayMs = 1_000, maxDelayMs = 60_000, stableConnectionMs = 30_000, random = random)

    @Test
    fun delays_doubleFromTheInitialDelay_andCapAtTheMax() {
        val upper = policy(PinnedRandom(1.0))
        assertEquals(
            listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L),
            (0..7).map { upper.delayMs(it) },
        )
    }

    @Test
    fun jitter_lowerBound_isHalfTheBase() {
        val lower = policy(PinnedRandom(0.0))
        assertEquals(listOf(500L, 1_000L, 2_000L, 30_000L), listOf(0, 1, 2, 10).map { lower.delayMs(it) })
    }

    @Test
    fun seededJitter_alwaysStaysWithinHalfToFullBase() {
        val seeded = policy(Random(20_261_130))
        val bases = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L)
        repeat(1_000) {
            bases.forEachIndexed { attempt, base ->
                val delay = seeded.delayMs(attempt)
                assertTrue("attempt $attempt delay $delay", delay in base / 2..base)
            }
        }
    }

    @Test
    fun hugeAttemptCounts_doNotOverflow() {
        assertEquals(60_000L, policy(PinnedRandom(1.0)).delayMs(10_000))
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeAttempt_isRejected() {
        policy(Random(1)).delayMs(-1)
    }

    @Test
    fun attemptResets_afterAStableConnection() {
        val p = policy(Random(1))
        assertEquals(0, p.nextAttempt(attempt = 5, liveDurationMs = 30_000))
        assertEquals(6, p.nextAttempt(attempt = 5, liveDurationMs = 29_999))
        assertEquals(6, p.nextAttempt(attempt = 5, liveDurationMs = null))
    }

    @Test
    fun budget_allowsMaxAttemptsInTheWindow_thenRefuses() {
        val budget = AttemptBudget(maxAttempts = 20, windowMs = 300_000)
        repeat(20) { assertTrue(budget.tryAcquire(nowElapsed = it.toLong())) }
        assertFalse(budget.tryAcquire(nowElapsed = 20))
        assertEquals(300_000L, budget.nextAllowedAt(nowElapsed = 20))
    }

    @Test
    fun budget_slides_asOldAttemptsLeaveTheWindow() {
        val budget = AttemptBudget(maxAttempts = 2, windowMs = 1_000)
        assertTrue(budget.tryAcquire(0))
        assertTrue(budget.tryAcquire(500))
        assertFalse(budget.tryAcquire(999))
        assertTrue("the attempt at 0 has left the window", budget.tryAcquire(1_000))
        assertFalse(budget.tryAcquire(1_499))
        assertEquals(1_500L, budget.nextAllowedAt(1_499))
    }

    @Test
    fun budget_refusedAttempts_doNotConsumeTheBudget() {
        val budget = AttemptBudget(maxAttempts = 1, windowMs = 1_000)
        assertTrue(budget.tryAcquire(0))
        repeat(5) { assertFalse(budget.tryAcquire(10L + it)) }
        assertTrue(budget.tryAcquire(1_000))
    }

    @Test
    fun budget_nextAllowedAt_isNull_whenNotFull() {
        val budget = AttemptBudget(maxAttempts = 3, windowMs = 1_000)
        assertNull(budget.nextAllowedAt(0))
        budget.tryAcquire(0)
        assertNull(budget.nextAllowedAt(0))
    }

    @Test
    fun defaults_comeFromMarketConstants() {
        val p = BackoffPolicy(random = PinnedRandom(1.0))
        assertEquals(1_000L, p.delayMs(0))
        assertEquals(60_000L, p.delayMs(20))
        assertEquals(0, p.nextAttempt(3, liveDurationMs = 30_000))
        val budget = AttemptBudget()
        repeat(20) { assertTrue(budget.tryAcquire(0)) }
        assertFalse(budget.tryAcquire(0))
    }
}
