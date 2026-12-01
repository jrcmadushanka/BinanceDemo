package com.civdevops.binancedemo.ui

import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.civdevops.binancedemo.MainActivity
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.core.designsystem.chart.CANDLESTICK_CHART_TAG
import com.civdevops.binancedemo.core.testing.fakes.FakeMarketFeed
import com.civdevops.binancedemo.core.testing.fakes.FakeStartupProbe
import com.civdevops.binancedemo.domain.startup.ProbeResult
import com.civdevops.binancedemo.feature.home.HOME_BUY_TAG
import com.civdevops.binancedemo.feature.home.HOME_TOTAL_TAG
import com.civdevops.binancedemo.feature.home.TRADE_ROW_TAG
import com.civdevops.binancedemo.feature.settings.SIGN_OUT_TAG
import com.civdevops.binancedemo.feature.splash.WARNING_SHEET_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_CONFIRM_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_DONE_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_INPUT_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_RECEIPT_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_REVIEW_TAG
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The startup warning (spec §6.1), Settings (§6.9), trade details (§6.8) and the chart (§6.5). The
 * activity is launched by each test, after the fakes are scripted.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class StartupAndSettingsTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createEmptyComposeRule()

    @Inject lateinit var probe: FakeStartupProbe

    @Inject lateinit var feed: FakeMarketFeed

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun inject() = hiltRule.inject()

    @After
    fun close() {
        scenario?.close()
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    private fun text(@StringRes id: Int, vararg args: Any): String =
        ApplicationProvider.getApplicationContext<android.content.Context>().getString(id, *args)

    private fun waitForTag(tag: String) = composeRule.waitUntil(TIMEOUT) {
        composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForText(value: String) = composeRule.waitUntil(TIMEOUT) {
        composeRule.onAllNodes(hasText(value, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun signInDemo() {
        waitForText(text(R.string.login_demo))
        composeRule.onNodeWithText(text(R.string.login_demo)).performClick()
        waitForTag(HOME_TOTAL_TAG)
    }

    @Test
    fun u1_aProbeFailure_showsTheWarningSheet_retryReprobes_andContinueReachesLogin() {
        probe.result = ProbeResult.Unreachable
        launch()

        waitForTag(WARNING_SHEET_TAG)
        composeRule.onNodeWithText(text(R.string.warning_unreachable)).assertIsDisplayed()

        probe.result = ProbeResult.Restricted
        composeRule.onNodeWithText(text(R.string.action_retry)).performClick()
        waitForText(text(R.string.warning_restricted))

        composeRule.onNodeWithText(text(R.string.action_continue)).performClick()
        composeRule.waitUntil(TIMEOUT) {
            composeRule.onAllNodesWithTag(WARNING_SHEET_TAG).fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText(text(R.string.login_demo)).assertIsDisplayed()
    }

    @Test
    fun settings_switchTheTheme_showDiagnostics_andSignOutReturnsToLogin() {
        launch()
        signInDemo()

        composeRule.onNodeWithTag(SETTINGS_BUTTON_TAG).performClick()
        waitForText(text(R.string.settings_diagnostics))
        composeRule.onNodeWithText(text(R.string.theme_light)).performClick()
        composeRule.onNodeWithText(text(R.string.theme_system)).performClick()
        composeRule.onNodeWithText(text(R.string.diag_host)).performScrollTo().assertIsDisplayed()
        // The host in use: the primary, or the secondary if the offline test transports already failed over.
        waitForText("https://")
        composeRule.onNodeWithText("https://", substring = true).performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag(SIGN_OUT_TAG).performScrollTo().performClick()

        waitForText(text(R.string.login_demo))
    }

    @Test
    fun aHistoryRow_opensTheTradeDetails() {
        launch()
        signInDemo()
        feed.pushPrice("60000.00")
        composeRule.onNodeWithTag(HOME_BUY_TAG).performScrollTo().performClick()
        waitForTag(TRADE_INPUT_TAG)
        composeRule.onNodeWithTag(TRADE_INPUT_TAG).performTextInput("500")
        composeRule.waitUntil(TIMEOUT) {
            runCatching { composeRule.onNodeWithTag(TRADE_REVIEW_TAG).assertIsEnabled() }.isSuccess
        }
        composeRule.onNodeWithTag(TRADE_REVIEW_TAG).performClick()
        waitForTag(TRADE_CONFIRM_TAG)
        feed.pushPrice("60000.00")
        composeRule.onNodeWithTag(TRADE_CONFIRM_TAG).performClick()
        waitForTag(TRADE_RECEIPT_TAG)
        composeRule.onNodeWithTag(TRADE_DONE_TAG).performClick()

        composeRule.onNodeWithText(text(R.string.nav_history)).performClick()
        waitForTag(TRADE_ROW_TAG)
        composeRule.onNodeWithTag(TRADE_ROW_TAG).performClick()

        waitForText(text(R.string.trade_details))
        composeRule.onNodeWithText(text(R.string.trade_detail_integrity_pending)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithContentDescription(text(R.string.nav_back)).performClick()
        waitForTag(TRADE_ROW_TAG)
        composeRule.onNodeWithText(text(R.string.trade_details)).assertDoesNotExist()
    }

    @Test
    fun theMarketTab_drawsTheChart_fromTheCandles() {
        launch()
        signInDemo()
        feed.pushPrice("60000.00")
        feed.pushCandles("59000.00", "60000.00", "61000.00")

        composeRule.onNodeWithText(text(R.string.nav_market)).performClick()

        waitForTag(CANDLESTICK_CHART_TAG)
        composeRule.onNodeWithTag(CANDLESTICK_CHART_TAG).assertIsDisplayed()
    }

    private companion object {
        const val TIMEOUT = 10_000L
    }
}
