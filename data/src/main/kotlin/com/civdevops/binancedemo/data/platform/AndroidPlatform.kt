package com.civdevops.binancedemo.data.platform

import android.content.ContentResolver
import android.os.SystemClock
import android.provider.Settings
import com.civdevops.binancedemo.domain.time.BootCounter
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.IdGenerator
import com.civdevops.binancedemo.domain.time.WallClock
import java.util.UUID

/** Monotonic time since boot, including deep sleep (spec §7.6). */
class AndroidElapsedClock : ElapsedClock {
    override fun elapsedMillis(): Long = SystemClock.elapsedRealtime()
}

/** The device wall clock. Use the server clock for trade times (spec §7.6). */
class SystemWallClock : WallClock {
    override fun nowMillis(): Long = System.currentTimeMillis()
}

class UuidIdGenerator : IdGenerator {
    override fun newId(): String = UUID.randomUUID().toString()
}

/** `Settings.Global.BOOT_COUNT`; 0 if the platform does not report it. */
class AndroidBootCounter(private val resolver: ContentResolver) : BootCounter {
    override fun bootCount(): Int = Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, 0)
}
