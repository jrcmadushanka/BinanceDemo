package com.civdevops.binancedemo.domain.time

import com.civdevops.binancedemo.domain.testing.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerClockTest {

    private val clock = FakeClock(wallMillis = 999_000L, elapsed = 700L)
    private val serverClock = ServerClock(wall = clock, elapsed = clock, syncIntervalMs = 1_800_000L)

    /** Request sent at elapsed 500, response received at 700 (RTT 200 ms), server said 1,000,000. */
    private fun syncOnce() =
        serverClock.onServerTime(serverTimeMs = 1_000_000L, sentElapsed = 500L, receivedElapsed = 700L)

    @Test
    fun beforeSync_fallsBackToWallTime_andIsNotSynced() {
        assertEquals(ServerTime(millis = 999_000L, synced = false), serverClock.now())
        assertNull(serverClock.offsetMs)
        assertTrue(serverClock.needsSync())
    }

    @Test
    fun offset_accountsForHalfTheRoundTrip() {
        syncOnce()
        // server time at receive = 1,000,000 + 200 / 2 = 1,000,100; wall at receive = 999,000.
        assertEquals(1_100L, serverClock.offsetMs)
        assertEquals(ServerTime(millis = 1_000_100L, synced = true), serverClock.now())
    }

    @Test
    fun now_advancesWithTheMonotonicClock() {
        syncOnce()
        clock.advance(5_000)
        assertEquals(ServerTime(millis = 1_005_100L, synced = true), serverClock.now())
    }

    @Test
    fun now_ignoresWallClockJumps() {
        syncOnce()
        clock.jumpWall(3_600_000)
        clock.advance(1_000)
        assertEquals(ServerTime(millis = 1_001_100L, synced = true), serverClock.now())
    }

    @Test
    fun needsSync_onlyAfterTheSyncInterval() {
        syncOnce()
        clock.advance(1_799_999)
        assertFalse(serverClock.needsSync())
        clock.advance(1)
        assertTrue(serverClock.needsSync())
    }

    @Test
    fun requestResync_flagsASyncWithoutDroppingTheCurrentOne() {
        syncOnce()
        serverClock.requestResync()
        assertTrue(serverClock.needsSync())
        assertEquals(ServerTime(millis = 1_000_100L, synced = true), serverClock.now())
        syncOnce()
        assertFalse(serverClock.needsSync())
    }

    @Test
    fun aLaterSync_replacesTheEarlierOne() {
        syncOnce()
        clock.advance(10_000) // elapsed 10,700, wall 1,009,000
        serverClock.onServerTime(serverTimeMs = 2_000_000L, sentElapsed = 10_600L, receivedElapsed = 10_700L)
        assertEquals(ServerTime(millis = 2_000_050L, synced = true), serverClock.now())
        assertEquals(2_000_050L - 1_009_000L, serverClock.offsetMs)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aNegativeRoundTrip_isRejected() {
        serverClock.onServerTime(serverTimeMs = 1_000_000L, sentElapsed = 800L, receivedElapsed = 700L)
    }

    @Test
    fun serverClock_isAWallClock_returningServerTime() {
        syncOnce()
        val asWallClock: WallClock = serverClock
        assertEquals(1_000_100L, asWallClock.nowMillis())
    }

    @Test
    fun defaultSyncInterval_isThirtyMinutes() {
        val defaultClock = ServerClock(wall = clock, elapsed = clock)
        defaultClock.onServerTime(serverTimeMs = 1_000_000L, sentElapsed = 700L, receivedElapsed = 700L)
        clock.advance(1_799_999)
        assertFalse(defaultClock.needsSync())
        clock.advance(1)
        assertTrue(defaultClock.needsSync())
    }

    // --- snapshot / restore (spec Phase 2: the sync survives a process restart on the same boot) ---

    @Test
    fun snapshot_isNull_beforeTheFirstSync() {
        assertNull(serverClock.snapshot(bootCount = 3))
    }

    @Test
    fun snapshot_carriesTheSyncAndTheBootCount() {
        syncOnce()
        assertEquals(
            ClockSnapshot(serverTimeAtReceive = 1_000_100L, elapsedAtReceive = 700L, offsetMs = 1_100L, bootCount = 3),
            serverClock.snapshot(bootCount = 3),
        )
    }

    @Test
    fun restore_onTheSameBoot_continuesFromTheSavedSync() {
        syncOnce()
        val saved = serverClock.snapshot(bootCount = 3)
        clock.advance(60_000) // the process restarts a minute later

        val restarted = ServerClock(wall = clock, elapsed = clock, syncIntervalMs = 1_800_000L)
        assertTrue(restarted.restore(saved, bootCount = 3))

        assertEquals(ServerTime(millis = 1_060_100L, synced = true), restarted.now())
        assertEquals(1_100L, restarted.offsetMs)
        assertFalse(restarted.needsSync())
        clock.advance(1_740_000) // 30 minutes after the original sync
        assertTrue(restarted.needsSync())
    }

    @Test
    fun restore_afterAReboot_isIgnored() {
        syncOnce()
        val saved = serverClock.snapshot(bootCount = 3)

        val restarted = ServerClock(wall = clock, elapsed = clock)
        assertFalse(restarted.restore(saved, bootCount = 4))
        assertEquals(ServerTime(millis = 999_000L, synced = false), restarted.now())
    }

    @Test
    fun restore_fromTheFutureOfTheMonotonicClock_isIgnored() {
        val saved =
            ClockSnapshot(serverTimeAtReceive = 5_000_000L, elapsedAtReceive = 701L, offsetMs = 0L, bootCount = 3)
        assertFalse(serverClock.restore(saved, bootCount = 3))
        assertNull(serverClock.offsetMs)
    }

    @Test
    fun restore_neverReplacesALiveSync() {
        syncOnce()
        val older = ClockSnapshot(serverTimeAtReceive = 5L, elapsedAtReceive = 1L, offsetMs = 7L, bootCount = 3)
        assertFalse(serverClock.restore(older, bootCount = 3))
        assertEquals(1_100L, serverClock.offsetMs)
    }

    @Test
    fun restore_ofNothing_isFalse() {
        assertFalse(serverClock.restore(null, bootCount = 3))
    }
}
