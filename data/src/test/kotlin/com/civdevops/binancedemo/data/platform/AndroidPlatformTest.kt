package com.civdevops.binancedemo.data.platform

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AndroidPlatformTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun bootCount_readsTheGlobalSetting() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 12)
        assertEquals(12, AndroidBootCounter(context.contentResolver).bootCount())
    }

    @Test
    fun elapsedClock_isElapsedRealtime() {
        assertEquals(SystemClock.elapsedRealtime(), AndroidElapsedClock().elapsedMillis())
    }

    @Test
    fun wallClock_isTheSystemTime() {
        val before = System.currentTimeMillis()
        val now = SystemWallClock().nowMillis()
        assertTrue(now >= before && now <= System.currentTimeMillis())
    }

    @Test
    fun ids_areUniqueUuids() {
        val generator = UuidIdGenerator()
        val id = generator.newId()
        assertEquals(36, id.length)
        assertNotEquals(id, generator.newId())
    }
}
