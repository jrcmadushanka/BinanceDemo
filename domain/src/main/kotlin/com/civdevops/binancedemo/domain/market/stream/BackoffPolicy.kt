package com.civdevops.binancedemo.domain.market.stream

import com.civdevops.binancedemo.domain.market.BINANCE_WS_ATTEMPT_WINDOW_MS
import com.civdevops.binancedemo.domain.market.BINANCE_WS_MAX_ATTEMPTS_PER_5_MINUTES
import com.civdevops.binancedemo.domain.market.BINANCE_WS_RETRY_INITIAL_DELAY_MS
import com.civdevops.binancedemo.domain.market.BINANCE_WS_RETRY_MAX_DELAY_MS
import com.civdevops.binancedemo.domain.market.BINANCE_WS_STABLE_CONNECTION_SECONDS
import kotlin.random.Random

/**
 * Reconnect delays for the WebSocket. Exponential backoff with jitter: `min(max, initial ×
 * 2^attempt) × random(0.5..1)`.
 */
class BackoffPolicy(
    private val initialDelayMs: Long = BINANCE_WS_RETRY_INITIAL_DELAY_MS,
    private val maxDelayMs: Long = BINANCE_WS_RETRY_MAX_DELAY_MS,
    private val stableConnectionMs: Long = BINANCE_WS_STABLE_CONNECTION_SECONDS * MILLIS_PER_SECOND,
    private val random: Random = Random.Default,
) {
    /** Delay before reconnect number [attempt] (starts at 0). */
    fun delayMs(attempt: Int): Long {
        require(attempt >= 0) { "attempt must be >= 0, was $attempt" }
        var base = minOf(maxDelayMs, initialDelayMs)
        var doublings = attempt
        // Stop once we hit the cap so a huge attempt number can't overflow.
        while (doublings > 0 && base < maxDelayMs) {
            base = minOf(maxDelayMs, base * 2)
            doublings--
        }
        return (base * random.nextDouble(JITTER_MIN, JITTER_MAX)).toLong()
    }

    /**
     * Attempt number for the next reconnect. Goes back to 0 if the connection was LIVE long enough
     * to count as stable, otherwise it goes up. [liveDurationMs] is null if it never got LIVE.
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
 * Limits new WebSocket connects to [maxAttempts] in any [windowMs] (sliding window). Not thread
 * safe, the stream manager only uses it while holding its mutex.
 */
class AttemptBudget(
    private val maxAttempts: Int = BINANCE_WS_MAX_ATTEMPTS_PER_5_MINUTES,
    private val windowMs: Long = BINANCE_WS_ATTEMPT_WINDOW_MS,
) {
    private val attempts = ArrayDeque<Long>()

    /** Records an attempt if there's room. Refused attempts aren't recorded. */
    fun tryAcquire(nowElapsed: Long): Boolean {
        evictExpired(nowElapsed)
        if (attempts.size >= maxAttempts) return false
        attempts.addLast(nowElapsed)
        return true
    }

    /** When the next attempt is allowed, or null if one is allowed right now. */
    fun nextAllowedAt(nowElapsed: Long): Long? {
        evictExpired(nowElapsed)
        return if (attempts.size >= maxAttempts) attempts.first() + windowMs else null
    }

    private fun evictExpired(nowElapsed: Long) {
        while (attempts.isNotEmpty() && nowElapsed - attempts.first() >= windowMs) attempts.removeFirst()
    }
}
