package com.civdevops.binancedemo.domain.testing

import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.IdGenerator
import com.civdevops.binancedemo.domain.time.WallClock

/**
 * Fake wall and monotonic clocks. [advance] moves both like normal time passing, [jumpWall] only
 * moves the wall clock like the user changing the phone's time.
 */
class FakeClock(var wallMillis: Long = 1_764_500_000_000L, var elapsed: Long = 1_000_000L) :
    WallClock,
    ElapsedClock {
    override fun nowMillis(): Long = wallMillis

    override fun elapsedMillis(): Long = elapsed

    fun advance(millis: Long) {
        wallMillis += millis
        elapsed += millis
    }

    fun jumpWall(millis: Long) {
        wallMillis += millis
    }
}

/** Returns `id-1`, `id-2`, … */
class SequentialIdGenerator(private val prefix: String = "id") : IdGenerator {
    private var next = 1

    override fun newId(): String = "$prefix-${next++}"
}
