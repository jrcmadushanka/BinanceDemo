package com.civdevops.binancedemo.domain.security

/**
 * Hints that the device or app might be modified. These are easy to get around, they're only a
 * heads up.
 */
enum class RiskSignal {
    SU_BINARY,
    TEST_KEYS,
    DEBUGGABLE_SYSTEM,
    EMULATOR,
    APP_DEBUGGABLE,
    DEBUGGER_ATTACHED,
    KEYS_NOT_HARDWARE_BACKED,
}

/**
 * What the checks found at cold start. This is only for showing the user, it doesn't change trading
 * or sign in and nothing gets sent anywhere.
 */
data class DeviceRisk(val signals: Set<RiskSignal>) {

    /**
     * Signals that are worth showing the Home banner for. Emulators usually report test keys, a
     * debuggable system image and software only keys anyway, so on an emulator we only show the
     * banner for a `su` binary or a debuggable release build. The others only show up in Settings
     * so people testing on an emulator don't get nagged. An attached debugger is just a developer
     * session, so Settings only too.
     */
    val bannerSignals: Set<RiskSignal>
        get() = signals intersect if (RiskSignal.EMULATOR in signals) EMULATOR_BANNER else DEVICE_BANNER

    companion object {
        val NONE = DeviceRisk(emptySet())

        private val DEVICE_BANNER = setOf(
            RiskSignal.SU_BINARY,
            RiskSignal.TEST_KEYS,
            RiskSignal.DEBUGGABLE_SYSTEM,
            RiskSignal.APP_DEBUGGABLE,
            RiskSignal.KEYS_NOT_HARDWARE_BACKED,
        )
        private val EMULATOR_BANNER = setOf(RiskSignal.SU_BINARY, RiskSignal.APP_DEBUGGABLE)
    }
}

/** Runs the checks. Must run off the main thread and finish quickly. */
fun interface DeviceRiskDetector {
    suspend fun detect(): DeviceRisk
}

object RiskBanner {
    /**
     * Show the banner if the flag is on, there's a banner signal, and the user hasn't dismissed it
     * for this app version yet.
     */
    fun visible(risk: DeviceRisk?, enabled: Boolean, dismissedVersion: Long?, appVersion: Long): Boolean =
        enabled && risk != null && risk.bannerSignals.isNotEmpty() && dismissedVersion != appVersion
}
