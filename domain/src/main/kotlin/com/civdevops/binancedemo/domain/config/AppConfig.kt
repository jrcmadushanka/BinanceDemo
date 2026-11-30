package com.civdevops.binancedemo.domain.config

import com.civdevops.binancedemo.domain.money.Decimal
import com.civdevops.binancedemo.domain.money.Scales
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.money.floorTo
import com.civdevops.binancedemo.domain.money.isNegative
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The complete feature-flag set (spec §6.11), with the documented defaults. Remote Config (Phase 5)
 * only changes these values; it never changes accounting, security or rate-limit rules (spec §3 #11).
 */
data class AppConfig(
    val pingBinanceOnStart: Boolean = true,
    val allowDemoUsers: Boolean = true,
    val allowEmailLogin: Boolean = true,
    val allowGoogleLogin: Boolean = true,
    /** Applied only when a profile is created, then stored on it (spec §3 #11). */
    val initialDemoCredit: Usd = DEFAULT_CREDIT,
    val enableTrading: Boolean = true,
    val enablePortfolioReset: Boolean = true,
    val enablePushNotifications: Boolean = true,
    val enablePortfolioHistoryChart: Boolean = true,
    val enableDeviceRiskWarning: Boolean = true,
) {
    companion object {
        val DEFAULT_CREDIT: Usd = Usd.parse("10000.00")
        private val MIN_CREDIT: Decimal = decimal("100")
        private val MAX_CREDIT: Decimal = decimal("1000000")

        /**
         * `INITIAL_DEMO_CREDIT_USD` clamped to 100–1,000,000 and floored to the cent. A missing or
         * negative value is invalid and falls back to the default.
         */
        fun clampCredit(value: Decimal?): Usd {
            if (value == null || value.isNegative) return DEFAULT_CREDIT
            val clamped = when {
                value < MIN_CREDIT -> MIN_CREDIT
                value > MAX_CREDIT -> MAX_CREDIT
                else -> value
            }
            return Usd.of(clamped.floorTo(Scales.USD))
        }
    }
}

/** Typed app configuration as a flow (spec §6.11). */
interface ConfigRepository {
    val config: StateFlow<AppConfig>
}

/** The built-in defaults. Phase 5 replaces it with Remote Config over the XML defaults. */
class StaticConfigRepository(config: AppConfig = AppConfig()) : ConfigRepository {
    private val state = MutableStateFlow(config)
    override val config: StateFlow<AppConfig> = state.asStateFlow()

    fun update(config: AppConfig) {
        state.value = config
    }
}

enum class LoginOption { DEMO, EMAIL, GOOGLE }

object LoginOptions {
    /**
     * The sign-in options to show (spec §6.2): a provider is hidden when its flag is off or the build
     * has no Firebase config. If nothing is left, the demo is shown anyway, so a bad remote config
     * can never lock users out.
     */
    fun visible(config: AppConfig, firebaseAvailable: Boolean): Set<LoginOption> {
        val options = buildSet {
            if (config.allowDemoUsers) add(LoginOption.DEMO)
            if (config.allowEmailLogin && firebaseAvailable) add(LoginOption.EMAIL)
            if (config.allowGoogleLogin && firebaseAvailable) add(LoginOption.GOOGLE)
        }
        return options.ifEmpty { setOf(LoginOption.DEMO) }
    }
}
