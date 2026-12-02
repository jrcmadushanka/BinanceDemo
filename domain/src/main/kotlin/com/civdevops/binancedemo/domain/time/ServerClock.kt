package com.civdevops.binancedemo.domain.time

import com.civdevops.binancedemo.domain.market.BINANCE_SERVER_TIME_SYNC_INTERVAL_SECONDS
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** A saved [ServerClock] sync. Only valid on the same boot ([bootCount]). */
data class ClockSnapshot(
    val serverTimeAtReceive: Long,
    val elapsedAtReceive: Long,
    val offsetMs: Long,
    val bootCount: Int,
)

/** A server time reading. [synced] is false if we fell back to the device clock. */
data class ServerTime(val millis: Long, val synced: Boolean)

/**
 * Binance server time, synced from `/api/v3/time`.
 *
 * After a sync it moves forward with the monotonic clock, so changing the phone's clock doesn't
 * affect it: `now = serverTimeAtReceive + (elapsedNow − elapsedAtReceive)`. Before the first sync
 * it just uses wall time with `synced = false`. Use this for trade `executedAt` and event age
 * logging. For staleness, backoff and cooldowns use [ElapsedClock].
 */
class ServerClock(
    private val wall: WallClock,
    private val elapsed: ElapsedClock,
    private val syncIntervalMs: Long = BINANCE_SERVER_TIME_SYNC_INTERVAL_SECONDS * MILLIS_PER_SECOND,
) : WallClock {

    private data class Sync(val serverTimeAtReceive: Long, val elapsedAtReceive: Long, val offsetMs: Long)

    private data class State(val sync: Sync? = null, val resyncRequested: Boolean = false)

    private val state = MutableStateFlow(State())

    /** Server time minus device time at the last sync. Null before the first sync. */
    val offsetMs: Long? get() = state.value.sync?.offsetMs

    /**
     * Records a `/api/v3/time` response. [sentElapsed] and [receivedElapsed] are taken around the
     * request and we add half the round trip to the server time.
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

    /** Current sync so it can be saved. Null before the first sync. */
    fun snapshot(bootCount: Int): ClockSnapshot? = state.value.sync?.let {
        ClockSnapshot(it.serverTimeAtReceive, it.elapsedAtReceive, it.offsetMs, bootCount)
    }

    /**
     * Restores a saved sync after the process restarts. Only used if it's the same boot (monotonic
     * clock resets on reboot), it isn't ahead of the monotonic clock, and we haven't already synced
     * in this process. Returns true if it was used.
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

    /** Ask for a new sync (e.g. on `ACTION_TIME_CHANGED`) but keep the current reading for now. */
    fun requestResync() {
        state.update { it.copy(resyncRequested = true) }
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
    }
}
