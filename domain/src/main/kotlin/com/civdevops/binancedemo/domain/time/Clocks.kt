package com.civdevops.binancedemo.domain.time

/**
 * Wall-clock time in epoch milliseconds. It can jump (user changes, NTP), so use it only for display
 * and wall deadlines that must survive a reboot. Named `WallClock` to avoid `kotlin.time.Clock`.
 */
fun interface WallClock {
    fun nowMillis(): Long
}

/**
 * Monotonic time in milliseconds since boot (`SystemClock.elapsedRealtime()` on Android). Use it for
 * staleness, backoff and cooldowns (spec §7.6).
 */
fun interface ElapsedClock {
    fun elapsedMillis(): Long
}

/** Creates unique ids, e.g. a `clientOrderId` (spec §6.6). Injected so tests are deterministic. */
fun interface IdGenerator {
    fun newId(): String
}
