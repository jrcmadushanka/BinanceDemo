package com.civdevops.binancedemo.data.security

import com.civdevops.binancedemo.domain.security.DeviceRisk
import com.civdevops.binancedemo.domain.security.DeviceRiskDetector
import com.civdevops.binancedemo.domain.security.RiskSignal
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** What the device risk checks read (spec §6.14). The Android implementation is a thin wrapper. */
interface SystemProbe {
    fun fileExists(path: String): Boolean
    val buildTags: String?

    /** `Build.TYPE`: `userdebug` and `eng` images run with `ro.debuggable=1`. */
    val buildType: String?
    val fingerprint: String
    val model: String
    val hardware: String
    val product: String
    val isReleaseBuild: Boolean
    val appDebuggable: Boolean
    val debuggerConnected: Boolean

    /** Null if it could not be determined (no key yet, or the Keystore did not answer). */
    val keysHardwareBacked: Boolean?
}

/**
 * Heuristic checks (spec §6.14): file existence and build properties only. No package queries, no
 * native code, nothing sent anywhere.
 */
class DeviceRiskChecks(private val probe: SystemProbe, private val io: CoroutineDispatcher) : DeviceRiskDetector {

    override suspend fun detect(): DeviceRisk = withContext(io) { DeviceRisk(signals()) }

    internal fun signals(): Set<RiskSignal> = buildSet {
        if (SU_PATHS.any(probe::fileExists)) add(RiskSignal.SU_BINARY)
        if (probe.buildTags?.contains("test-keys") == true) add(RiskSignal.TEST_KEYS)
        if (probe.buildType in DEBUGGABLE_TYPES) add(RiskSignal.DEBUGGABLE_SYSTEM)
        if (isEmulator()) add(RiskSignal.EMULATOR)
        if (probe.isReleaseBuild && probe.appDebuggable) add(RiskSignal.APP_DEBUGGABLE)
        if (probe.debuggerConnected) add(RiskSignal.DEBUGGER_ATTACHED)
        if (probe.keysHardwareBacked == false) add(RiskSignal.KEYS_NOT_HARDWARE_BACKED)
    }

    private fun isEmulator(): Boolean {
        val fingerprint = probe.fingerprint.lowercase()
        val model = probe.model.lowercase()
        val product = probe.product.lowercase()
        return fingerprint.startsWith("generic") ||
            fingerprint.contains("emulator") ||
            EMULATOR_HARDWARE.any { probe.hardware.lowercase().contains(it) } ||
            model.contains("emulator") ||
            model.contains("android sdk built for") ||
            EMULATOR_PRODUCTS.any { product.contains(it) }
    }

    companion object {
        val SU_PATHS = listOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/data/local/bin/su",
            "/data/local/xbin/su",
            "/data/local/su",
            "/system/sd/xbin/su",
            "/system/bin/failsafe/su",
            "/vendor/bin/su",
        )
        private val DEBUGGABLE_TYPES = setOf("userdebug", "eng")
        private val EMULATOR_HARDWARE = listOf("goldfish", "ranchu")
        private val EMULATOR_PRODUCTS = listOf("sdk_gphone", "sdk_google", "google_sdk", "emulator", "simulator")
    }
}
