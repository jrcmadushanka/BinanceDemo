package com.civdevops.binancedemo.domain.market.stream

import com.civdevops.binancedemo.domain.market.BINANCE_WS_ATTEMPT_WINDOW_MS
import com.civdevops.binancedemo.domain.market.BINANCE_WS_MAX_ATTEMPTS_PER_5_MINUTES
import com.civdevops.binancedemo.domain.market.BINANCE_WS_RETRY_INITIAL_DELAY_MS
import com.civdevops.binancedemo.domain.market.BINANCE_WS_RETRY_MAX_DELAY_MS
import com.civdevops.binancedemo.domain.market.BINANCE_WS_STABLE_CONNECTION_SECONDS
import kotlin.random.Random

/**
 * WebSocket reconnect delays (spec §7.5): exponential backoff with jitter,
 * `min(max, initial × 2^attempt) × random(0.5..1)`.
 */
class BackoffPolicy(
    private val initialDelayMs: Long = BINANCE_WS_RETRY_INITIAL_DELAY_MS,
    private val maxDelayMs: Long = BINANCE_WS_RETRY_MAX_DELAY_MS,
    private val stableConnectionMs: Long = BINANCE_WS_STABLE_CONNECTION_SECONDS * MILLIS_PER_SECOND,
    private val random: Random = Random.Default,
) {
    /** Delay before reconnect [attempt] (0-based). */
    fun delayMs(attempt: Int): Long {
        require(attempt >= 0) { "attempt must be >= 0, was $attempt" }
        var base = minOf(maxDelayMs, initialDelayMs)
        var doublings = attempt
        // Stops at the cap, so huge attempt counts neither overflow nor loop needlessly.
        while (doublings > 0 && base < maxDelayMs) {
            base = minOf(maxDelayMs, base * 2)
            doublings--
        }
        return (base * random.nextDouble(JITTER_MIN, JITTER_MAX)).toLong()
    }

    /**
     * The attempt number to use after a connection ends. It resets to 0 if the connection stayed LIVE
     * for at least the stable period; otherwise it grows. [liveDurationMs] is null if it never got LIVE.
     */
    fun nextAttempt(attempt: Int, liveDurationMs: Long?): Int =
        if (liveDurationMs != null && liveDurationMs >= stableConnectionMs) 0 else attempt + 1

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
        const val JITTER_MIN = 0.5
        const val JITTER_MAX = 1.0
    }
}

/**
 * Sliding-window budget for new WebSocket connection attempts (spec §7.4): at most [maxAttempts]
 * within any [windowMs]. Not thread-safe: the single stream manager owns it under its mutex.
 */
class AttemptBudget(
    private val maxAttempts: Int = BINANCE_WS_MAX_ATTEMPTS_PER_5_MINUTES,
    private val windowMs: Long = BINANCE_WS_ATTEMPT_WINDOW_MS,
) {
    private val attempts = ArrayDeque<Long>()

    /** Records an attempt at [nowElapsed] if the budget allows it. A refused attempt is not recorded. */
    fun tryAcquire(nowElapsed: Long): Boolean {
        evictExpired(nowElapsed)
        if (attempts.size >= maxAttempts) return false
        attempts.addLast(nowElapsed)
        return true
    }

    /** When the next attempt is allowed if the budget is full now, or null if one is allowed now. */
    fun nextAllowedAt(nowElapsed: Long): Long? {
        evictExpired(nowElapsed)
        return if (attempts.size >= maxAttempts) attempts.first() + windowMs else null
    }

    private fun evictExpired(nowElapsed: Long) {
        while (attempts.isNotEmpty() && nowElapsed - attempts.first() >= windowMs) attempts.removeFirst()
    }
}
