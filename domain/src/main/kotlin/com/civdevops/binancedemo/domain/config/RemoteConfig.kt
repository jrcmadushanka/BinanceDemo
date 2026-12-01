package com.civdevops.binancedemo.domain.config

import com.civdevops.binancedemo.domain.diagnostics.CrashReporter
import com.civdevops.binancedemo.domain.money.Decimal
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimalOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The Remote Config keys (spec §6.11). This is the complete list. */
object ConfigKeys {
    const val PING_BINANCE_ON_START = "PING_BINANCE_ON_START"
    const val ALLOW_DEMO_USERS = "ALLOW_DEMO_USERS"
    const val ALLOW_EMAIL_LOGIN = "ALLOW_EMAIL_LOGIN"
    const val ALLOW_GOOGLE_LOGIN = "ALLOW_GOOGLE_LOGIN"
    const val INITIAL_DEMO_CREDIT_USD = "INITIAL_DEMO_CREDIT_USD"
    const val ENABLE_TRADING = "ENABLE_TRADING"
    const val ENABLE_PORTFOLIO_RESET = "ENABLE_PORTFOLIO_RESET"
    const val ENABLE_PUSH_NOTIFICATIONS = "ENABLE_PUSH_NOTIFICATIONS"
    const val ENABLE_PORTFOLIO_HISTORY_CHART = "ENABLE_PORTFOLIO_HISTORY_CHART"
    const val ENABLE_DEVICE_RISK_WARNING = "ENABLE_DEVICE_RISK_WARNING"

    val ALL: List<String> = listOf(
        PING_BINANCE_ON_START,
        ALLOW_DEMO_USERS,
        ALLOW_EMAIL_LOGIN,
        ALLOW_GOOGLE_LOGIN,
        INITIAL_DEMO_CREDIT_USD,
        ENABLE_TRADING,
        ENABLE_PORTFOLIO_RESET,
        ENABLE_PUSH_NOTIFICATIONS,
        ENABLE_PORTFOLIO_HISTORY_CHART,
        ENABLE_DEVICE_RISK_WARNING,
    )
}

/** A value that could not be used as is. The raw value is not kept: it is never logged. */
data class ConfigIssue(val key: String, val reason: Reason) {
    enum class Reason { NOT_A_BOOLEAN, NOT_A_NUMBER, OUT_OF_RANGE }
}

data class ParsedConfig(val config: AppConfig, val issues: List<ConfigIssue>)

/**
 * Raw string values → typed [AppConfig] (spec §6.11). A missing key keeps its default; a value of the
 * wrong type falls back to the default; an out-of-range credit is clamped. Each such value is an issue.
 */
object AppConfigParser {
    private val TRUE = setOf("1", "true", "t", "yes", "y", "on")
    private val FALSE = setOf("0", "false", "f", "no", "n", "off")
    private val MIN_CREDIT: Decimal = AppConfig.MIN_CREDIT
    private val MAX_CREDIT: Decimal = AppConfig.MAX_CREDIT

    fun parse(values: Map<String, String>): ParsedConfig {
        val issues = mutableListOf<ConfigIssue>()
        val defaults = AppConfig()

        fun flag(key: String, default: Boolean): Boolean {
            val raw = values[key] ?: return default
            return when (raw.trim().lowercase()) {
                in TRUE -> true
                in FALSE -> false
                else -> default.also { issues += ConfigIssue(key, ConfigIssue.Reason.NOT_A_BOOLEAN) }
            }
        }

        fun credit(): Usd {
            val key = ConfigKeys.INITIAL_DEMO_CREDIT_USD
            val raw = values[key] ?: return defaults.initialDemoCredit
            val number = decimalOrNull(raw.trim())
            val issue = when {
                number == null -> ConfigIssue.Reason.NOT_A_NUMBER
                number < MIN_CREDIT || number > MAX_CREDIT -> ConfigIssue.Reason.OUT_OF_RANGE
                else -> null
            }
            issue?.let { issues += ConfigIssue(key, it) }
            // clampCredit treats null and negative values as invalid: they fall back to the default.
            return AppConfig.clampCredit(number)
        }

        // Keys are read in alphabetical order so issues come out in a stable order.
        val allowDemo = flag(ConfigKeys.ALLOW_DEMO_USERS, defaults.allowDemoUsers)
        val allowEmail = flag(ConfigKeys.ALLOW_EMAIL_LOGIN, defaults.allowEmailLogin)
        val allowGoogle = flag(ConfigKeys.ALLOW_GOOGLE_LOGIN, defaults.allowGoogleLogin)
        val riskWarning = flag(ConfigKeys.ENABLE_DEVICE_RISK_WARNING, defaults.enableDeviceRiskWarning)
        val historyChart = flag(ConfigKeys.ENABLE_PORTFOLIO_HISTORY_CHART, defaults.enablePortfolioHistoryChart)
        val reset = flag(ConfigKeys.ENABLE_PORTFOLIO_RESET, defaults.enablePortfolioReset)
        val push = flag(ConfigKeys.ENABLE_PUSH_NOTIFICATIONS, defaults.enablePushNotifications)
        val trading = flag(ConfigKeys.ENABLE_TRADING, defaults.enableTrading)
        val credit = credit()
        val ping = flag(ConfigKeys.PING_BINANCE_ON_START, defaults.pingBinanceOnStart)

        val config = AppConfig(
            pingBinanceOnStart = ping,
            allowDemoUsers = allowDemo,
            allowEmailLogin = allowEmail,
            allowGoogleLogin = allowGoogle,
            initialDemoCredit = credit,
            enableTrading = trading,
            enablePortfolioReset = reset,
            enablePushNotifications = push,
            enablePortfolioHistoryChart = historyChart,
            enableDeviceRiskWarning = riskWarning,
        )
        return ParsedConfig(config, issues)
    }
}

/**
 * Remote Config as raw strings. [activated] holds only values that came from the server and are
 * active now; it is empty until something has been fetched and activated.
 */
interface ConfigSource {
    val activated: StateFlow<Map<String, String>>

    /** Activates the values fetched in an earlier session. Local and fast. */
    suspend fun activateCached()

    /** Fetches and activates new values. A failure keeps the active values. */
    suspend fun fetchAndActivate()
}

/** Startup step 2 (spec §6.1): activate the cached config; anything slower runs in the background. */
fun interface ConfigStartup {
    suspend fun prepare()
}

/**
 * Typed config with the resolution order of spec §6.11: activated remote → cached activated → XML
 * [defaults]. The config is a [StateFlow], so a change lands between operations, never inside one:
 * the order use case reads the rules once, at its start.
 */
class RemoteConfigRepository(
    private val defaults: Map<String, String>,
    private val source: ConfigSource,
    private val scope: CoroutineScope,
    private val reporter: CrashReporter,
) : ConfigRepository,
    ConfigStartup {
    override val config: StateFlow<AppConfig> = source.activated
        .map(::resolve)
        .stateIn(scope, SharingStarted.Eagerly, resolve(source.activated.value, log = false))

    /** Startup step 2: activate the cached values now, fetch new ones in the background. */
    override suspend fun prepare() {
        guarded { source.activateCached() }
        scope.launch { guarded { source.fetchAndActivate() } }
    }

    private fun resolve(remote: Map<String, String>): AppConfig = resolve(remote, log = true)

    private fun resolve(remote: Map<String, String>, log: Boolean): AppConfig {
        val parsed = AppConfigParser.parse(defaults + remote)
        if (log) parsed.issues.forEach { reporter.log("Remote Config: ${it.key} ignored (${it.reason})") }
        return parsed.config
    }

    /** A config failure never breaks startup: the active values stay. */
    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            reporter.recordNonFatal(e)
        }
    }
}
