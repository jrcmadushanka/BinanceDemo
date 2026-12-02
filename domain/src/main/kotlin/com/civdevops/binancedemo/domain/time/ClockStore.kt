package com.civdevops.binancedemo.domain.time

/** Saves the [ServerClock] sync so it survives a process restart (DataStore on Android). */
interface ClockStore {
    suspend fun load(): ClockSnapshot?

    suspend fun save(snapshot: ClockSnapshot)
}

/**
 * Device boot count (`Settings.Global.BOOT_COUNT` on Android). If it changed the monotonic clock
 * was reset, so any elapsed deadlines or clock syncs from before are useless.
 */
fun interface BootCounter {
    fun bootCount(): Int
}
