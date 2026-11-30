package com.civdevops.binancedemo.domain.time

import com.civdevops.binancedemo.domain.market.BINANCE_SERVER_TIME_SYNC_INTERVAL_SECONDS
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** A persisted [ServerClock] sync. Valid only on the boot that recorded it ([bootCount]). */
data class ClockSnapshot(
    val serverTimeAtReceive: Long,
    val elapsedAtReceive: Long,
    val offsetMs: Long,
    val bootCount: Int,
)

/** A server-time reading. [synced] is false when it fell back to the device's wall clock. */
data class ServerTime(val millis: Long, val synced: Boolean)

/**
 * Binance server time (spec §7.6), synced from `/api/v3/time`.
 *
 * After a sync it advances on the monotonic clock, so wall-clock jumps don't affect it:
 * `now = serverTimeAtReceive + (elapsedNow − elapsedAtReceive)`. Before the first sync it falls back
 * to wall time with `synced = false`. Use it for trade `executedAt` and event-age diagnostics; use
 * [ElapsedClock] for staleness, backoff and cooldowns.
 */
class ServerClock(
    private val wall: WallClock,
    private val elapsed: ElapsedClock,
    private val syncIntervalMs: Long = BINANCE_SERVER_TIME_SYNC_INTERVAL_SECONDS * MILLIS_PER_SECOND,
) : WallClock {

    private data class Sync(val serverTimeAtReceive: Long, val elapsedAtReceive: Long, val offsetMs: Long)

    private data class State(val sync: Sync? = null, val resyncRequested: Boolean = false)

    private val state = MutableStateFlow(State())

    /** Server minus device wall time at the last sync, or null before the first sync. */
    val offsetMs: Long? get() = state.value.sync?.offsetMs

    /**
     * Records a `/api/v3/time` response. [sentElapsed] and [receivedElapsed] are monotonic times
     * around the request; half the round trip is added to the server time.
     */
    fun onServerTime(serverTimeMs: Long, sentElapsed: Long, receivedElapsed: Long) {
        val rtt = receivedElapsed - sentElapsed
        require(rtt >= 0) { "round trip must not be negative, was $rtt ms" }
        val serverTimeAtReceive = serverTimeMs + rtt / 2
        val offset = serverTimeAtReceive - wall.nowMillis()
        state.value = State(Sync(serverTimeAtReceive, receivedElapsed, offset), resyncRequested = false)
    }

    fun now(): ServerTime {
        val sync = state.value.sync ?: return ServerTime(wall.nowMillis(), synced = false)
        return ServerTime(sync.serverTimeAtReceive + (elapsed.elapsedMillis() - sync.elapsedAtReceive), synced = true)
    }

    override fun nowMillis(): Long = now().millis

    /** True before the first sync, after [syncIntervalMs], or after [requestResync]. */
    fun needsSync(): Boolean {
        val current = state.value
        val sync = current.sync ?: return true
        return current.resyncRequested || elapsed.elapsedMillis() - sync.elapsedAtReceive >= syncIntervalMs
    }

    /** The current sync for persisting (spec §7.6), or null before the first sync. */
    fun snapshot(bootCount: Int): ClockSnapshot? = state.value.sync?.let {
        ClockSnapshot(it.serverTimeAtReceive, it.elapsedAtReceive, it.offsetMs, bootCount)
    }

    /**
     * Restores a saved sync after a process restart. It is used only on the same boot (the monotonic
     * clock restarts on reboot), only if it is not ahead of the monotonic clock, and never replaces a
     * sync made in this process. Returns true if it was applied.
     */
    fun restore(snapshot: ClockSnapshot?, bootCount: Int): Boolean {
        val unusable = snapshot == null ||
            snapshot.bootCount != bootCount ||
            snapshot.elapsedAtReceive > elapsed.elapsedMillis()
        if (unusable) return false
        val sync = Sync(snapshot.serverTimeAtReceive, snapshot.elapsedAtReceive, snapshot.offsetMs)
        var applied = false
        state.update { current ->
            applied = current.sync == null
            if (applied) current.copy(sync = sync) else current
        }
        return applied
    }

    /** Asks for a fresh sync, e.g. on `ACTION_TIME_CHANGED`, while keeping the current reading. */
    fun requestResync() {
        state.update { it.copy(resyncRequested = true) }
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
    }
}
