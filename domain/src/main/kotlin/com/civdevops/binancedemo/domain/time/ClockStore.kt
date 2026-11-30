package com.civdevops.binancedemo.domain.time

/** Persists the [ServerClock] sync across process restarts (DataStore on Android). */
interface ClockStore {
    suspend fun load(): ClockSnapshot?

    suspend fun save(snapshot: ClockSnapshot)
}

/**
 * The device boot count (`Settings.Global.BOOT_COUNT` on Android). A change means the monotonic clock
 * restarted, so elapsed-time deadlines and clock syncs from before it are meaningless.
 */
fun interface BootCounter {
    fun bootCount(): Int
}
