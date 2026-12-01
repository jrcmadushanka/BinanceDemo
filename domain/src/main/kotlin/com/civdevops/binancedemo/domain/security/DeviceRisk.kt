package com.civdevops.binancedemo.domain.security

/** A heuristic sign that the device or build is modified (spec §6.14). Easy to bypass by design. */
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
 * What the detector found once at cold start (spec §6.14). Inform only: nothing here changes trading or
 * sign-in, and nothing is sent anywhere.
 */
data class DeviceRisk(val signals: Set<RiskSignal>) {

    /**
     * The signals that earn the Home banner. An emulator normally also reports test keys, a debuggable
     * system image and software-only keys, so on an emulator only a `su` binary or a debuggable release
     * build does; the rest appear in Settings only, so reviewers on emulators are not nagged. A
     * debugger attached is a developer's session and is listed in Settings only.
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

/** Runs the checks. Implementations must stay off the main thread and finish quickly (spec §6.14). */
fun interface DeviceRiskDetector {
    suspend fun detect(): DeviceRisk
}

object RiskBanner {
    /**
     * Whether Home shows the banner: the flag is on, a banner signal is present, and the user has not
     * dismissed it for this app version (spec §6.14: once per version after dismissal).
     */
    fun visible(risk: DeviceRisk?, enabled: Boolean, dismissedVersion: Long?, appVersion: Long): Boolean =
        enabled && risk != null && risk.bannerSignals.isNotEmpty() && dismissedVersion != appVersion
}
