package com.civdevops.binancedemo.domain.config

import com.civdevops.binancedemo.domain.config.ConfigIssue.Reason
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.testing.FakeConfigSource
import com.civdevops.binancedemo.domain.testing.RecordingCrashReporter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteConfigTest {

    /** The XML defaults, as `res/xml/remote_config_defaults.xml` ships them. */
    private val defaults = mapOf(
        ConfigKeys.PING_BINANCE_ON_START to "true",
        ConfigKeys.ALLOW_DEMO_USERS to "true",
        ConfigKeys.ALLOW_EMAIL_LOGIN to "true",
        ConfigKeys.ALLOW_GOOGLE_LOGIN to "true",
        ConfigKeys.INITIAL_DEMO_CREDIT_USD to "10000",
        ConfigKeys.ENABLE_TRADING to "true",
        ConfigKeys.ENABLE_PORTFOLIO_RESET to "true",
        ConfigKeys.ENABLE_PUSH_NOTIFICATIONS to "true",
        ConfigKeys.ENABLE_PORTFOLIO_HISTORY_CHART to "true",
        ConfigKeys.ENABLE_DEVICE_RISK_WARNING to "true",
    )

    // --- AppConfigParser ---

    @Test
    fun theXmlDefaults_parseToTheBuiltInDefaults_withNoIssues() {
        assertEquals(ParsedConfig(AppConfig(), emptyList()), AppConfigParser.parse(defaults))
    }

    @Test
    fun missingKeys_keepTheirDefaults() {
        assertEquals(ParsedConfig(AppConfig(), emptyList()), AppConfigParser.parse(emptyMap()))
    }

    @Test
    fun everyFlag_isRead() {
        val off = ConfigKeys.ALL.filter { it != ConfigKeys.INITIAL_DEMO_CREDIT_USD }.associateWith { "false" }

        val config = AppConfigParser.parse(off).config

        assertEquals(
            AppConfig(
                pingBinanceOnStart = false,
                allowDemoUsers = false,
                allowEmailLogin = false,
                allowGoogleLogin = false,
                enableTrading = false,
                enablePortfolioReset = false,
                enablePushNotifications = false,
                enablePortfolioHistoryChart = false,
                enableDeviceRiskWarning = false,
            ),
            config,
        )
    }

    @Test
    fun booleans_acceptRemoteConfigSpellings_caseInsensitively() {
        listOf("true", "TRUE", " yes ", "1", "on", "t", "y").forEach {
            assertTrue(it, AppConfigParser.parse(mapOf(ConfigKeys.ENABLE_TRADING to it)).config.enableTrading)
        }
        listOf("false", "False", "no", "0", "off", "f", "n").forEach {
            assertFalse(it, AppConfigParser.parse(mapOf(ConfigKeys.ENABLE_TRADING to it)).config.enableTrading)
        }
    }

    @Test
    fun aMalformedBoolean_fallsBackToItsDefault_andIsAnIssue() {
        val parsed = AppConfigParser.parse(
            mapOf(ConfigKeys.ENABLE_TRADING to "maybe", ConfigKeys.ALLOW_DEMO_USERS to ""),
        )

        assertTrue(parsed.config.enableTrading)
        assertTrue(parsed.config.allowDemoUsers)
        assertEquals(
            listOf(
                ConfigIssue(ConfigKeys.ALLOW_DEMO_USERS, Reason.NOT_A_BOOLEAN),
                ConfigIssue(ConfigKeys.ENABLE_TRADING, Reason.NOT_A_BOOLEAN),
            ),
            parsed.issues,
        )
    }

    @Test
    fun theCredit_isReadAsADecimal_andFlooredToTheCent() {
        assertEquals(Usd.parse("1000.00"), credit("1000"))
        assertEquals(Usd.parse("2500.55"), credit(" 2500.559 "))
        assertEquals(Usd.parse("100000.00"), credit("1e5"))
    }

    @Test
    fun theCredit_isClampedTo100To1Million_andAnOutOfRangeValueIsAnIssue() {
        assertEquals(Usd.parse("100.00"), credit("5"))
        assertEquals(Usd.parse("1000000.00"), credit("99999999"))
        assertEquals(
            listOf(ConfigIssue(ConfigKeys.INITIAL_DEMO_CREDIT_USD, Reason.OUT_OF_RANGE)),
            AppConfigParser.parse(mapOf(ConfigKeys.INITIAL_DEMO_CREDIT_USD to "5")).issues,
        )
        assertEquals(
            listOf(ConfigIssue(ConfigKeys.INITIAL_DEMO_CREDIT_USD, Reason.OUT_OF_RANGE)),
            AppConfigParser.parse(mapOf(ConfigKeys.INITIAL_DEMO_CREDIT_USD to "99999999")).issues,
        )
        assertEquals(
            emptyList<ConfigIssue>(),
            AppConfigParser.parse(mapOf(ConfigKeys.INITIAL_DEMO_CREDIT_USD to "100")).issues,
        )
        assertEquals(
            emptyList<ConfigIssue>(),
            AppConfigParser.parse(mapOf(ConfigKeys.INITIAL_DEMO_CREDIT_USD to "1000000")).issues,
        )
    }

    @Test
    fun anInvalidCredit_fallsBackToTheDefault() {
        listOf("ten thousand", "", "-500", "NaN", "1,000").forEach {
            val parsed = AppConfigParser.parse(mapOf(ConfigKeys.INITIAL_DEMO_CREDIT_USD to it))
            assertEquals(it, AppConfig.DEFAULT_CREDIT, parsed.config.initialDemoCredit)
            assertEquals(it, 1, parsed.issues.size)
        }
    }

    @Test
    fun unknownKeys_areIgnored() {
        assertEquals(ParsedConfig(AppConfig(), emptyList()), AppConfigParser.parse(mapOf("SOMETHING_ELSE" to "x")))
    }

    private fun credit(raw: String): Usd =
        AppConfigParser.parse(mapOf(ConfigKeys.INITIAL_DEMO_CREDIT_USD to raw)).config.initialDemoCredit

    // --- RemoteConfigRepository ---

    private val reporter = RecordingCrashReporter()

    private fun TestScope.repository(source: FakeConfigSource) =
        RemoteConfigRepository(defaults, source, backgroundScope, reporter)

    @Test
    fun beforeAnyActivation_theXmlDefaultsApply() = runTest(UnconfinedTestDispatcher()) {
        val repo = repository(FakeConfigSource(server = mapOf(ConfigKeys.ENABLE_TRADING to "false")))

        assertEquals(AppConfig(), repo.config.value)
    }

    @Test
    fun cachedValues_applyAtStartup_thenTheFetchedOnesOverrideThem() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeConfigSource(
            cached = mapOf(ConfigKeys.INITIAL_DEMO_CREDIT_USD to "5000"),
            server = mapOf(ConfigKeys.ENABLE_TRADING to "false"),
            online = false,
        )
        val repo = repository(source)

        repo.prepare()
        runCurrent()

        assertEquals(
            "offline: the last activated values",
            AppConfig(initialDemoCredit = Usd.parse("5000.00")),
            repo.config.value,
        )

        source.online = true
        source.fetchAndActivate()

        assertEquals(
            "remote over XML; a key the server dropped is back to its default",
            AppConfig(enableTrading = false),
            repo.config.value,
        )
    }

    @Test
    fun prepare_fetchesInTheBackground() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeConfigSource(server = mapOf(ConfigKeys.ALLOW_EMAIL_LOGIN to "false"))
        val repo = repository(source)

        repo.prepare()
        runCurrent()

        assertEquals(1, source.fetches)
        assertFalse(repo.config.value.allowEmailLogin)
    }

    @Test
    fun aThrowingFetch_keepsTheActiveConfig_andIsReported() = runTest(UnconfinedTestDispatcher()) {
        val source = FakeConfigSource(cached = mapOf(ConfigKeys.ENABLE_TRADING to "false"), online = true)
        source.throwOnFetch = true
        val repo = repository(source)

        repo.prepare()
        runCurrent()

        assertFalse(repo.config.value.enableTrading)
        assertEquals(1, reporter.errors.size)
    }

    @Test
    fun invalidRemoteValues_fallBackToTheXmlDefault_andAreLogged_withoutTheirValue() =
        runTest(UnconfinedTestDispatcher()) {
            val source = FakeConfigSource(cached = mapOf(ConfigKeys.ENABLE_TRADING to "secret-garbage"))
            val repo = repository(source)

            repo.prepare()
            runCurrent()

            assertTrue(repo.config.value.enableTrading)
            assertTrue(reporter.logs.any { ConfigKeys.ENABLE_TRADING in it })
            assertFalse(reporter.logs.any { "secret-garbage" in it })
        }

    @Test
    fun everySignInOptionOff_stillShowsTheDemo() = runTest(UnconfinedTestDispatcher()) {
        val off = mapOf(
            ConfigKeys.ALLOW_DEMO_USERS to "false",
            ConfigKeys.ALLOW_EMAIL_LOGIN to "false",
            ConfigKeys.ALLOW_GOOGLE_LOGIN to "false",
        )
        val repo = repository(FakeConfigSource(server = off))

        repo.prepare()
        runCurrent()

        assertEquals(
            setOf(LoginOption.DEMO),
            LoginOptions.visible(repo.config.value, emailAvailable = true, googleAvailable = true),
        )
    }
}
