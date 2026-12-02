package com.civdevops.binancedemo.data.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android adapters on Robolectric, which doesn't have a Keystore. A missing Keystore should show up
 * as "unknown" (risk probe) and "key missing" (ledger MAC) and not crash. The real Keystore code is
 * tested on a device in EncryptedDatabaseTest.
 */
@RunWith(AndroidJUnit4::class)
class AndroidAdaptersTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun systemProbe_readsBuildPropertiesAndFiles() {
        val probe = AndroidSystemProbe(context, isReleaseBuild = true)
        val file = File(context.cacheDir, "probe-check").apply { writeText("x") }

        assertTrue(probe.fileExists(file.path))
        assertFalse(probe.fileExists(File(context.cacheDir, "absent").path))
        assertTrue(probe.isReleaseBuild)
        assertFalse(probe.debuggerConnected)
        assertEquals(android.os.Build.FINGERPRINT.orEmpty(), probe.fingerprint)
        assertEquals(android.os.Build.MODEL.orEmpty(), probe.model)
        assertEquals(android.os.Build.HARDWARE.orEmpty(), probe.hardware)
        assertEquals(android.os.Build.PRODUCT.orEmpty(), probe.product)
        assertEquals(android.os.Build.TAGS, probe.buildTags)
        assertEquals(android.os.Build.TYPE, probe.buildType)
        val debuggable = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        assertEquals(debuggable, probe.appDebuggable)
        // Without a Keystore we don't know the key level, so it's null and not "software".
        assertNull(probe.keysHardwareBacked)
    }

    @Test
    fun macProvider_withoutAKeystore_reportsNoKey() {
        assertNull(KeystoreMacProvider().mac("p1", byteArrayOf(1, 2, 3)))
        assertEquals("ledger_mac_p1", KeystoreMacProvider.alias("p1"))
    }
}
