package com.civdevops.binancedemo.domain.security

import com.civdevops.binancedemo.domain.security.RiskSignal.APP_DEBUGGABLE
import com.civdevops.binancedemo.domain.security.RiskSignal.DEBUGGABLE_SYSTEM
import com.civdevops.binancedemo.domain.security.RiskSignal.DEBUGGER_ATTACHED
import com.civdevops.binancedemo.domain.security.RiskSignal.EMULATOR
import com.civdevops.binancedemo.domain.security.RiskSignal.KEYS_NOT_HARDWARE_BACKED
import com.civdevops.binancedemo.domain.security.RiskSignal.SU_BINARY
import com.civdevops.binancedemo.domain.security.RiskSignal.TEST_KEYS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §6.14: which signal combinations show the Home banner and which stay in Settings. */
class DeviceRiskTest {

    private fun banner(vararg signals: RiskSignal) = DeviceRisk(signals.toSet()).bannerSignals

    @Test
    fun aRootedPhone_getsTheBanner() {
        assertEquals(setOf(SU_BINARY), banner(SU_BINARY))
        assertEquals(setOf(TEST_KEYS, DEBUGGABLE_SYSTEM), banner(TEST_KEYS, DEBUGGABLE_SYSTEM))
        assertEquals(setOf(KEYS_NOT_HARDWARE_BACKED), banner(KEYS_NOT_HARDWARE_BACKED))
        assertEquals(setOf(APP_DEBUGGABLE), banner(APP_DEBUGGABLE))
    }

    @Test
    fun anEmulator_withItsUsualSignals_isSettingsOnly() {
        assertEquals(emptySet<RiskSignal>(), banner(EMULATOR))
        assertEquals(emptySet<RiskSignal>(), banner(EMULATOR, TEST_KEYS, DEBUGGABLE_SYSTEM, KEYS_NOT_HARDWARE_BACKED))
    }

    @Test
    fun aRootedEmulator_stillGetsTheBanner() {
        assertEquals(setOf(SU_BINARY), banner(EMULATOR, SU_BINARY, TEST_KEYS))
        assertEquals(setOf(APP_DEBUGGABLE), banner(EMULATOR, APP_DEBUGGABLE))
    }

    @Test
    fun anAttachedDebugger_isSettingsOnly() {
        assertEquals(emptySet<RiskSignal>(), banner(DEBUGGER_ATTACHED))
        assertEquals(emptySet<RiskSignal>(), DeviceRisk.NONE.bannerSignals)
    }

    @Test
    fun theBanner_needsTheFlag_aSignal_andNoDismissalForThisVersion() {
        val rooted = DeviceRisk(setOf(SU_BINARY))

        assertTrue(RiskBanner.visible(rooted, enabled = true, dismissedVersion = null, appVersion = 2))
        assertTrue(
            "dismissed for an older version",
            RiskBanner.visible(rooted, true, dismissedVersion = 1, appVersion = 2),
        )
        assertFalse(RiskBanner.visible(rooted, true, dismissedVersion = 2, appVersion = 2))
        assertFalse(RiskBanner.visible(rooted, enabled = false, dismissedVersion = null, appVersion = 2))
        assertFalse(RiskBanner.visible(DeviceRisk(setOf(EMULATOR)), true, null, 2))
        assertFalse("still checking", RiskBanner.visible(null, true, null, 2))
    }
}
