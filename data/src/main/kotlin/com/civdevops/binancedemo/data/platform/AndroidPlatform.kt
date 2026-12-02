package com.civdevops.binancedemo.data.platform

import android.content.ContentResolver
import android.os.SystemClock
import android.provider.Settings
import com.civdevops.binancedemo.domain.time.BootCounter
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.IdGenerator
import com.civdevops.binancedemo.domain.time.WallClock
import java.util.UUID

/** Monotonic time since boot, deep sleep included. */
class AndroidElapsedClock : ElapsedClock {
    override fun elapsedMillis(): Long = SystemClock.elapsedRealtime()
}

/** Device clock. Use the server clock for trade times. */
class SystemWallClock : WallClock {
    override fun nowMillis(): Long = System.currentTimeMillis()
}

class UuidIdGenerator : IdGenerator {
    override fun newId(): String = UUID.randomUUID().toString()
}

/** `Settings.Global.BOOT_COUNT`, or 0 if the device doesn't have it. */
class AndroidBootCounter(private val resolver: ContentResolver) : BootCounter {
    override fun bootCount(): Int = Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, 0)
}
