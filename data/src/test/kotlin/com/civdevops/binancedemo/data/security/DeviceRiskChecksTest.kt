package com.civdevops.binancedemo.data.security

import com.civdevops.binancedemo.domain.security.DeviceRisk
import com.civdevops.binancedemo.domain.security.RiskSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Spec §6.14: each signal from a fake [SystemProbe]. */
class DeviceRiskChecksTest {

    /** A clean retail phone; each test changes one property. */
    private data class FakeProbe(
        val files: Set<String> = emptySet(),
        override val buildTags: String? = "release-keys",
        override val buildType: String? = "user",
        override val fingerprint: String = "google/husky/husky:15/AP4A/123:user/release-keys",
        override val model: String = "Pixel 8 Pro",
        override val hardware: String = "husky",
        override val product: String = "husky",
        override val isReleaseBuild: Boolean = true,
        override val appDebuggable: Boolean = false,
        override val debuggerConnected: Boolean = false,
        override val keysHardwareBacked: Boolean? = true,
    ) : SystemProbe {
        override fun fileExists(path: String) = path in files
    }

    private fun signals(probe: FakeProbe) = DeviceRiskChecks(probe, Dispatchers.Unconfined).signals()

    @Test
    fun aCleanPhone_hasNoSignals() = runTest {
        assertEquals(DeviceRisk.NONE, DeviceRiskChecks(FakeProbe(), Dispatchers.Unconfined).detect())
    }

    @Test
    fun suInAnyCommonPath_isDetected() {
        DeviceRiskChecks.SU_PATHS.forEach { path ->
            assertEquals(path, setOf(RiskSignal.SU_BINARY), signals(FakeProbe(files = setOf(path))))
        }
        assertEquals(emptySet<RiskSignal>(), signals(FakeProbe(files = setOf("/system/bin/sh"))))
    }

    @Test
    fun testKeys_andDebuggableSystem() {
        assertEquals(setOf(RiskSignal.TEST_KEYS), signals(FakeProbe(buildTags = "dev-keys,test-keys")))
        assertEquals(emptySet<RiskSignal>(), signals(FakeProbe(buildTags = null)))
        assertEquals(setOf(RiskSignal.DEBUGGABLE_SYSTEM), signals(FakeProbe(buildType = "userdebug")))
        assertEquals(setOf(RiskSignal.DEBUGGABLE_SYSTEM), signals(FakeProbe(buildType = "eng")))
    }

    @Test
    fun emulatorHeuristics() {
        listOf(
            FakeProbe(fingerprint = "generic/sdk/generic:8.0"),
            FakeProbe(hardware = "ranchu"),
            FakeProbe(hardware = "goldfish"),
            FakeProbe(model = "Android SDK built for x86"),
            FakeProbe(product = "sdk_gphone64_x86_64"),
            FakeProbe(model = "Emulator"),
        ).forEach { probe -> assertEquals(probe.toString(), setOf(RiskSignal.EMULATOR), signals(probe)) }
    }

    @Test
    fun appDebuggable_countsOnlyForARelease() {
        assertEquals(setOf(RiskSignal.APP_DEBUGGABLE), signals(FakeProbe(appDebuggable = true)))
        assertEquals(emptySet<RiskSignal>(), signals(FakeProbe(appDebuggable = true, isReleaseBuild = false)))
    }

    @Test
    fun debugger_andSoftwareKeys() {
        assertEquals(setOf(RiskSignal.DEBUGGER_ATTACHED), signals(FakeProbe(debuggerConnected = true)))
        assertEquals(setOf(RiskSignal.KEYS_NOT_HARDWARE_BACKED), signals(FakeProbe(keysHardwareBacked = false)))
        assertEquals("unknown is not a signal", emptySet<RiskSignal>(), signals(FakeProbe(keysHardwareBacked = null)))
    }
}
