package com.civdevops.binancedemo.ui

import androidx.annotation.StringRes
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.civdevops.binancedemo.MainActivity
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.core.designsystem.chart.LINE_CHART_TAG
import com.civdevops.binancedemo.core.testing.fakes.FakeMarketFeed
import com.civdevops.binancedemo.data.db.DatabaseHolder
import com.civdevops.binancedemo.di.FakeDeviceRisk
import com.civdevops.binancedemo.di.FakeHistoryCandles
import com.civdevops.binancedemo.domain.portfolio.HistoryRange
import com.civdevops.binancedemo.domain.security.DeviceRisk
import com.civdevops.binancedemo.domain.security.RiskSignal
import com.civdevops.binancedemo.feature.home.HOME_BUY_TAG
import com.civdevops.binancedemo.feature.home.HOME_TOTAL_TAG
import com.civdevops.binancedemo.feature.portfolio.HISTORY_CHANGE_TAG
import com.civdevops.binancedemo.feature.portfolio.HISTORY_CHART_EMPTY_TAG
import com.civdevops.binancedemo.feature.portfolio.HISTORY_RETRY_TAG
import com.civdevops.binancedemo.feature.portfolio.PORTFOLIO_USD_TAG
import com.civdevops.binancedemo.feature.portfolio.RESET_BUTTON_TAG
import com.civdevops.binancedemo.feature.portfolio.RESET_CONFIRM_TAG
import com.civdevops.binancedemo.feature.portfolio.RESET_FIELD_TAG
import com.civdevops.binancedemo.feature.portfolio.historyRangeTag
import com.civdevops.binancedemo.feature.security.RISK_BANNER_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_CONFIRM_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_DONE_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_INPUT_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_MESSAGE_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_RECEIPT_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_REVIEW_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_SHEET_TAG
import com.civdevops.binancedemo.ui.SETTINGS_BUTTON_TAG
import com.civdevops.binancedemo.ui.common.INTEGRITY_BANNER_TAG
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The approved Stage 3 screens on the assembled app: X7 portfolio chart (spec §6.13 UI), X9 device
 * risk banner (§6.14) and the integrity lock (§9.4). Runs on Robolectric and on a device.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class Stage3UiTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject lateinit var feed: FakeMarketFeed

    @Inject lateinit var history: FakeHistoryCandles

    @Inject lateinit var deviceRisk: FakeDeviceRisk

    @Inject lateinit var database: DatabaseHolder

    @Before
    fun inject() = hiltRule.inject()

    private fun text(@StringRes id: Int, vararg args: Any): String = composeRule.activity.getString(id, *args)

    private fun tag(tag: String): SemanticsNodeInteraction = composeRule.onNodeWithTag(tag, useUnmergedTree = true)

    private fun waitForTag(tag: String) = composeRule.waitUntil(TIMEOUT) {
        composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForNoTag(tag: String) = composeRule.waitUntil(TIMEOUT) {
        composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
    }

    private fun waitForText(value: String) = composeRule.waitUntil(TIMEOUT) {
        composeRule.onAllNodes(hasText(value, substring = true), useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForDescription(value: String) = composeRule.waitUntil(TIMEOUT) {
        composeRule.onAllNodes(hasContentDescription(value)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForTagText(tag: String, value: String) = composeRule.waitUntil(TIMEOUT) {
        composeRule.onAllNodes(hasTestTag(tag) and hasText(value, substring = true), useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
    }

    private fun click(tagName: String) {
        tag(tagName).performScrollTo().performClick()
    }

    private fun signInDemo() {
        waitForText(text(R.string.login_demo))
        composeRule.onNodeWithText(text(R.string.login_demo)).performClick()
        waitForTag(HOME_TOTAL_TAG)
    }

    private fun openTab(@StringRes label: Int) {
        composeRule.onNodeWithText(text(label)).performClick()
        composeRule.waitForIdle()
    }

    /** Buys [usd] at [price] from Home and stops at the review or the receipt. */
    private fun startBuy(usd: String, price: String) {
        openTab(R.string.nav_home)
        feed.pushPrice(price)
        click(HOME_BUY_TAG)
        waitForTag(TRADE_INPUT_TAG)
        tag(TRADE_INPUT_TAG).performTextInput(usd)
        composeRule.waitUntil(TIMEOUT) { runCatching { tag(TRADE_REVIEW_TAG).assertIsEnabled() }.isSuccess }
        tag(TRADE_REVIEW_TAG).performClick()
        waitForTag(TRADE_CONFIRM_TAG)
        feed.pushPrice(price)
        tag(TRADE_CONFIRM_TAG).performClick()
    }

    private fun buy(usd: String, price: String) {
        startBuy(usd, price)
        waitForTag(TRADE_RECEIPT_TAG)
        tag(TRADE_DONE_TAG).performClick()
        waitForNoTag(TRADE_SHEET_TAG)
    }

    // X7: portfolio value history

    @Test
    fun x7_chartShowsTheChange_andARangeSwitchUpdatesTheSummary() {
        history.close = "55000.00"
        signInDemo()
        buy("1000", "50000.00")
        feed.pushPrice("55000.00")

        openTab(R.string.nav_portfolio)
        // 9,000 USD + 0.02 BTC × 55,000 = 10,100: +$100.00 (+1.00%) on the $10,000 seed.
        waitForTagText(HISTORY_CHANGE_TAG, "+$100.00")
        waitForDescription("Portfolio up 1.00% over 1 day")
        tag(LINE_CHART_TAG).assertExists()

        click(historyRangeTag(HistoryRange.WEEK))
        waitForDescription("Portfolio up 1.00% over 1 week")
        assertTrue(history.requested.contains(HistoryRange.WEEK))
    }

    @Test
    fun x7_nothingCached_showsTheEmptyState_andRetryLoadsTheChart() {
        history.empty = true
        signInDemo()
        openTab(R.string.nav_portfolio)
        waitForTag(HISTORY_CHART_EMPTY_TAG)

        history.empty = false
        click(HISTORY_RETRY_TAG)

        waitForTag(LINE_CHART_TAG)
        waitForNoTag(HISTORY_CHART_EMPTY_TAG)
    }

    // X9: device risk warning

    @Test
    fun x9_aRiskSignal_showsTheBanner_dismissStaysDismissed_andSettingsListsIt() {
        deviceRisk.risk = DeviceRisk(setOf(RiskSignal.SU_BINARY))
        signInDemo()
        waitForTag(RISK_BANNER_TAG)

        composeRule.onNode(
            hasText(text(R.string.risk_banner_dismiss)) and hasAnyAncestor(hasTestTag(RISK_BANNER_TAG)),
        ).performClick()
        waitForNoTag(RISK_BANNER_TAG)

        composeRule.activityRule.scenario.recreate()
        waitForTag(HOME_TOTAL_TAG)
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag(RISK_BANNER_TAG).fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag(SETTINGS_BUTTON_TAG).performClick()
        waitForText(text(R.string.risk_su_binary))
    }

    @Test
    fun x9_noSignal_noBanner() {
        signInDemo()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag(RISK_BANNER_TAG).fetchSemanticsNodes().isEmpty())
    }

    // Integrity sealing (spec §9.4)

    @Test
    fun integrity_aTamperedWallet_locksTrading_showsTheBanner_andResetIsTheWayOut() {
        signInDemo()
        buy("1000", "50000.00")

        runBlocking { database.get().openHelper.writableDatabase.execSQL("UPDATE wallet SET usd = '99999.00'") }

        startBuy("10", "50000.00")
        waitForTagText(TRADE_MESSAGE_TAG, text(R.string.error_integrity))
        // Tap outside the sheet (its scrim), as a user would.
        composeRule.onNode(hasContentDescription("Close sheet")).performClick()
        waitForNoTag(TRADE_SHEET_TAG)
        waitForTag(INTEGRITY_BANNER_TAG)

        // The banner's action opens Portfolio. Retried: the first tap can land while the sheet window closes.
        val bannerAction =
            hasText(text(R.string.integrity_banner_action)) and hasAnyAncestor(hasTestTag(INTEGRITY_BANNER_TAG))
        composeRule.waitUntil(TIMEOUT) {
            val opened = composeRule.onAllNodesWithTag(RESET_BUTTON_TAG, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
            if (!opened) runCatching { composeRule.onNode(bannerAction).performClick() }
            opened
        }
        click(RESET_BUTTON_TAG)
        waitForTag(RESET_FIELD_TAG)
        tag(RESET_FIELD_TAG).performScrollTo().performTextInput("RESET")
        click(RESET_CONFIRM_TAG)

        waitForTagText(PORTFOLIO_USD_TAG, "$10,000.00")
        waitForNoTag(INTEGRITY_BANNER_TAG)
        tag(PORTFOLIO_USD_TAG).assertTextEquals("$10,000.00")
    }

    private companion object {
        const val TIMEOUT = 10_000L
    }
}
