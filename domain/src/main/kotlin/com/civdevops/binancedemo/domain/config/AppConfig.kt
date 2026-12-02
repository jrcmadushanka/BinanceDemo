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
 * All the feature flags with their default values. Remote Config can change these values, but it
 * should never touch the accounting, security or rate limit logic.
 */
data class AppConfig(
    val pingBinanceOnStart: Boolean = true,
    val allowDemoUsers: Boolean = true,
    val allowEmailLogin: Boolean = true,
    val allowGoogleLogin: Boolean = true,
    /** Only used when a profile is created. After that the profile keeps its own value. */
    val initialDemoCredit: Usd = DEFAULT_CREDIT,
    val enableTrading: Boolean = true,
    val enablePortfolioReset: Boolean = true,
    val enablePushNotifications: Boolean = true,
    val enablePortfolioHistoryChart: Boolean = true,
    val enableDeviceRiskWarning: Boolean = true,
) {
    companion object {
        val DEFAULT_CREDIT: Usd = Usd.parse("10000.00")
        internal val MIN_CREDIT: Decimal = decimal("100")
        internal val MAX_CREDIT: Decimal = decimal("1000000")

        /**
         * Keeps the credit between 100 and 1,000,000 and drops anything below a cent. Missing or
         * negative values go back to the default.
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

interface ConfigRepository {
    val config: StateFlow<AppConfig>
}

/**
 * Config that never changes. Used for defaults and tests, the real app uses
 * [RemoteConfigRepository].
 */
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
     * Which sign in options to show. An option is hidden if its flag is off or the build can't
     * support it (email needs Firebase, Google needs Firebase and a web client id). If everything
     * ends up hidden we still show the demo option so a bad remote config can't lock people out.
     */
    fun visible(config: AppConfig, emailAvailable: Boolean, googleAvailable: Boolean): Set<LoginOption> {
        val options = buildSet {
            if (config.allowDemoUsers) add(LoginOption.DEMO)
            if (config.allowEmailLogin && emailAvailable) add(LoginOption.EMAIL)
            if (config.allowGoogleLogin && googleAvailable) add(LoginOption.GOOGLE)
        }
        return options.ifEmpty { setOf(LoginOption.DEMO) }
    }
}
