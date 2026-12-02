package com.civdevops.binancedemo.domain.time

/**
 * Wall clock time in epoch ms. This can jump (user changes it, NTP), so only use it for display and
 * for deadlines that need to survive a reboot. Called `WallClock` so it doesn't clash with
 * `kotlin.time.Clock`.
 */
fun interface WallClock {
    fun nowMillis(): Long
}

/**
 * Monotonic ms since boot (`SystemClock.elapsedRealtime()` on Android). Use this for staleness,
 * backoff and cooldowns.
 */
fun interface ElapsedClock {
    fun elapsedMillis(): Long
}

/** Makes unique ids like the `clientOrderId`. Injected so tests can control it. */
fun interface IdGenerator {
    fun newId(): String
}
