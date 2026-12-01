package com.civdevops.binancedemo.ui

import androidx.annotation.StringRes
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.civdevops.binancedemo.MainActivity
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.core.testing.fakes.FakeConnectivityMonitor
import com.civdevops.binancedemo.core.testing.fakes.FakeMarketFeed
import com.civdevops.binancedemo.core.testing.fakes.VALIDATED_NETWORK
import com.civdevops.binancedemo.domain.config.AppConfig
import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import com.civdevops.binancedemo.domain.market.StreamState
import com.civdevops.binancedemo.domain.market.SuspendReason
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.network.NetworkStatus
import com.civdevops.binancedemo.feature.history.HISTORY_EMPTY_TAG
import com.civdevops.binancedemo.feature.home.HOME_BTC_TAG
import com.civdevops.binancedemo.feature.home.HOME_BUY_TAG
import com.civdevops.binancedemo.feature.home.HOME_PRICE_TAG
import com.civdevops.binancedemo.feature.home.HOME_SELL_TAG
import com.civdevops.binancedemo.feature.home.HOME_TOTAL_TAG
import com.civdevops.binancedemo.feature.home.HOME_USD_TAG
import com.civdevops.binancedemo.feature.home.TRADE_ROW_TAG
import com.civdevops.binancedemo.feature.market.CHART_RETRY_TAG
import com.civdevops.binancedemo.feature.portfolio.PORTFOLIO_BTC_TAG
import com.civdevops.binancedemo.feature.portfolio.PORTFOLIO_USD_TAG
import com.civdevops.binancedemo.feature.portfolio.RESET_BUTTON_TAG
import com.civdevops.binancedemo.feature.portfolio.RESET_CONFIRM_TAG
import com.civdevops.binancedemo.feature.portfolio.RESET_FIELD_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_CONFIRM_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_DONE_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_INPUT_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_MAX_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_MESSAGE_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_RECEIPT_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_REVIEW_TAG
import com.civdevops.binancedemo.feature.trade.TRADE_SHEET_TAG
import com.civdevops.binancedemo.ui.common.MARKET_BANNER_TAG
import com.civdevops.binancedemo.ui.common.STATUS_CHIP_TAG
import com.civdevops.binancedemo.ui.common.TimeText
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec §11.3 U3–U14 on the assembled app: real ViewModels, use case and Room (in memory), with a fake
 * market feed, connectivity, session and config. Runs on Robolectric and on a device.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class UiScenariosTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject lateinit var feed: FakeMarketFeed

    @Inject lateinit var connectivity: FakeConnectivityMonitor

    @Inject lateinit var config: StaticConfigRepository

    @Before
    fun inject() = hiltRule.inject()

    private fun text(@StringRes id: Int, vararg args: Any): String = composeRule.activity.getString(id, *args)

    private fun tag(tag: String): SemanticsNodeInteraction = composeRule.onNodeWithTag(tag, useUnmergedTree = true)

    private fun waitForTag(tag: String) = composeRule.waitUntil(TIMEOUT) {
        composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForText(value: String) = composeRule.waitUntil(TIMEOUT) {
        composeRule.onAllNodes(
            hasText(value, substring = true),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForTagText(tag: String, value: String) = composeRule.waitUntil(TIMEOUT) {
        composeRule.onAllNodes(hasTestTag(tag) and hasText(value)).fetchSemanticsNodes().isNotEmpty()
    }

    /** Scrolls to the node first: on a small screen it may be below the fold. */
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

    /** Opens the sheet from Home, types [amount], reviews and confirms; returns at the receipt. */
    private fun trade(sideTag: String, amount: String?, price: String) {
        openTab(R.string.nav_home)
        feed.pushPrice(price)
        click(sideTag)
        waitForTag(TRADE_INPUT_TAG)
        if (amount == null) tag(TRADE_MAX_TAG).performClick() else tag(TRADE_INPUT_TAG).performTextInput(amount)
        composeRule.waitUntil(TIMEOUT) { runCatching { tag(TRADE_REVIEW_TAG).assertIsEnabled() }.isSuccess }
        tag(TRADE_REVIEW_TAG).performClick()
        waitForTag(TRADE_CONFIRM_TAG)
        feed.pushPrice(price)
        tag(TRADE_CONFIRM_TAG).performClick()
        waitForTag(TRADE_RECEIPT_TAG)
    }

    private fun closeReceipt() {
        tag(TRADE_DONE_TAG).performClick()
        composeRule.waitUntil(TIMEOUT) {
            composeRule.onAllNodesWithTag(TRADE_SHEET_TAG).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun u3_aNewDemoProfile_startsWithTenThousandDollarsAndNoBitcoin() {
        signInDemo()

        waitForTagText(HOME_TOTAL_TAG, "$10,000.00")
        tag(HOME_USD_TAG).assertTextEquals("$10,000.00")
        tag(HOME_BTC_TAG).assertTextEquals("0.00000000 BTC")
    }

    @Test
    fun u3_aConfiguredCredit_fundsTheNewDemoProfile() {
        config.update(AppConfig(initialDemoCredit = Usd.parse("1000.00")))

        signInDemo()

        waitForTagText(HOME_TOTAL_TAG, "$1,000.00")
    }

    @Test
    fun u4_aPushedQuote_updatesThePrice_andTheTotalFollowsAfterABuy() {
        signInDemo()
        feed.pushPrice("60000.00")
        waitForTagText(HOME_PRICE_TAG, "$60,000.00")

        trade(HOME_BUY_TAG, "1000", "60000.00")
        closeReceipt()
        feed.pushPrice("70000.00")

        // 0.01666666 BTC × 70,000 = 1,166.6662, floored to 1,166.66; plus $9,000.00 USD.
        waitForTagText(HOME_TOTAL_TAG, "$10,166.66")
    }

    @Test
    fun u5_buy_reviewConfirm_updatesHomePortfolioAndHistory() {
        signInDemo()

        trade(HOME_BUY_TAG, "1000", "60000.00")
        tag(TRADE_RECEIPT_TAG).assertIsDisplayed()
        closeReceipt()

        waitForTagText(HOME_USD_TAG, "$9,000.00")
        tag(HOME_BTC_TAG).assertTextEquals("0.01666666 BTC")
        openTab(R.string.nav_portfolio)
        waitForTagText(PORTFOLIO_USD_TAG, "$9,000.00")
        openTab(R.string.nav_history)
        waitForTag(TRADE_ROW_TAG)
        composeRule.onAllNodesWithTag(TRADE_ROW_TAG).fetchSemanticsNodes().let {
            check(it.size == 1) { "rows: ${it.size}" }
        }
        waitForText("$60,000.00")
    }

    @Test
    fun u6_sellAll_leavesNoBitcoin_andAddsTheExactProceeds() {
        signInDemo()
        trade(HOME_BUY_TAG, "1000", "60000.00")
        closeReceipt()

        trade(HOME_SELL_TAG, amount = null, price = "60000.00")
        closeReceipt()

        waitForTagText(HOME_BTC_TAG, "0.00000000 BTC")
        // 0.01666666 × 60,000 = 999.9996 → floor 999.99, so USD is $9,999.99.
        tag(HOME_USD_TAG).assertTextEquals("$9,999.99")
    }

    @Test
    fun u7_invalidInput_disablesReview_withTheReason() {
        signInDemo()
        feed.pushPrice("60000.00")
        click(HOME_BUY_TAG)
        waitForTag(TRADE_INPUT_TAG)
        tag(TRADE_REVIEW_TAG).assertIsNotEnabled()

        tag(TRADE_INPUT_TAG).performTextInput("0")
        waitForTagText(TRADE_MESSAGE_TAG, text(R.string.error_invalid_amount))
        tag(TRADE_REVIEW_TAG).assertIsNotEnabled()

        tag(TRADE_INPUT_TAG).performTextClearance()
        tag(TRADE_INPUT_TAG).performTextInput("20000")
        waitForTagText(TRADE_MESSAGE_TAG, text(R.string.error_insufficient_usd))
        tag(TRADE_REVIEW_TAG).assertIsNotEnabled()

        tag(TRADE_INPUT_TAG).performTextClearance()
        tag(TRADE_INPUT_TAG).performTextInput("abc")
        tag(TRADE_INPUT_TAG).assertTextContains("", substring = true)
        tag(TRADE_REVIEW_TAG).assertIsNotEnabled()
    }

    @Test
    fun u8_offline_showsTheBanner_blocksTrading_keepsWallets_andRecovers() {
        signInDemo()
        feed.pushPrice("60000.00")

        connectivity.status.value = NetworkStatus.OFFLINE
        feed.streamState.value = StreamState.Suspended(SuspendReason.OFFLINE)
        feed.pushStaleQuote("60000.00")
        waitForTag(MARKET_BANNER_TAG)
        tag(HOME_USD_TAG).assertTextEquals("$10,000.00")
        click(HOME_BUY_TAG)
        waitForTagText(TRADE_MESSAGE_TAG, text(R.string.error_stale))
        tag(TRADE_INPUT_TAG).performTextInput("100")
        tag(TRADE_REVIEW_TAG).assertIsNotEnabled()

        connectivity.status.value = VALIDATED_NETWORK
        feed.pushPrice("60000.00")
        composeRule.waitUntil(TIMEOUT) { runCatching { tag(TRADE_REVIEW_TAG).assertIsEnabled() }.isSuccess }
        composeRule.waitUntil(TIMEOUT) {
            composeRule.onAllNodesWithTag(MARKET_BANNER_TAG).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun u9_aStaleQuote_showsPriceStale_andDisablesTrading() {
        signInDemo()
        feed.pushStaleQuote("60000.00")

        waitForTagText(STATUS_CHIP_TAG, text(R.string.status_stale))
        click(HOME_BUY_TAG)
        waitForTagText(TRADE_MESSAGE_TAG, text(R.string.error_stale))
        tag(TRADE_INPUT_TAG).performTextInput("100")
        tag(TRADE_REVIEW_TAG).assertIsNotEnabled()
    }

    @Test
    fun u10_aRateLimit_showsPausedUntil_andRetryIsDisabled() {
        signInDemo()
        val until = 1_764_500_120_000L
        feed.rateLimit.value = RateLimitState.CoolingDown(1, until, 60_000)
        feed.streamState.value = StreamState.Suspended(SuspendReason.RATE_LIMITED)

        waitForTagText(STATUS_CHIP_TAG, text(R.string.status_paused_until, TimeText.time(until)))
        openTab(R.string.nav_market)
        waitForTag(CHART_RETRY_TAG)
        tag(CHART_RETRY_TAG).assertIsNotEnabled()
    }

    @Test
    fun u11_aDoubleTapOnConfirm_writesOneLedgerRow() {
        signInDemo()
        feed.pushPrice("60000.00")
        click(HOME_BUY_TAG)
        waitForTag(TRADE_INPUT_TAG)
        tag(TRADE_INPUT_TAG).performTextInput("1000")
        composeRule.waitUntil(TIMEOUT) { runCatching { tag(TRADE_REVIEW_TAG).assertIsEnabled() }.isSuccess }
        tag(TRADE_REVIEW_TAG).performClick()
        waitForTag(TRADE_CONFIRM_TAG)
        feed.pushPrice("60000.00")

        tag(TRADE_CONFIRM_TAG).performClick()
        runCatching { tag(TRADE_CONFIRM_TAG).performClick() }
        waitForTag(TRADE_RECEIPT_TAG)
        closeReceipt()

        openTab(R.string.nav_history)
        waitForTag(TRADE_ROW_TAG)
        composeRule.onAllNodesWithTag(TRADE_ROW_TAG).fetchSemanticsNodes().let {
            check(it.size == 1) { "rows: ${it.size}" }
        }
    }

    @Test
    fun u12_rotatingDuringTheSheet_keepsTheDraft_andPlacesNothing() {
        signInDemo()
        feed.pushPrice("60000.00")
        click(HOME_BUY_TAG)
        waitForTag(TRADE_INPUT_TAG)
        tag(TRADE_INPUT_TAG).performTextInput("250")

        composeRule.activityRule.scenario.recreate()

        waitForTag(TRADE_INPUT_TAG)
        tag(TRADE_INPUT_TAG).assertTextContains("250")
        tag(TRADE_REVIEW_TAG).assertIsEnabled()
        openTab(R.string.nav_history)
        waitForTag(HISTORY_EMPTY_TAG)
    }

    @Test
    fun u13_recreatingTheActivity_keepsBalancesAndHistory() {
        signInDemo()
        trade(HOME_BUY_TAG, "1000", "60000.00")
        closeReceipt()

        composeRule.activityRule.scenario.recreate()

        waitForTagText(HOME_USD_TAG, "$9,000.00")
        tag(HOME_BTC_TAG).assertTextEquals("0.01666666 BTC")
        openTab(R.string.nav_history)
        waitForTag(TRADE_ROW_TAG)
    }

    @Test
    fun u14_reset_needsTheTypedWord_andRestoresTheSeedState() {
        signInDemo()
        trade(HOME_BUY_TAG, "1000", "60000.00")
        closeReceipt()

        openTab(R.string.nav_portfolio)
        waitForTag(RESET_BUTTON_TAG)
        click(RESET_BUTTON_TAG)
        waitForTag(RESET_FIELD_TAG)
        tag(RESET_CONFIRM_TAG).performScrollTo().assertIsNotEnabled()
        tag(RESET_FIELD_TAG).performScrollTo().performTextInput("RESET")
        click(RESET_CONFIRM_TAG)

        waitForTagText(PORTFOLIO_USD_TAG, "$10,000.00")
        tag(PORTFOLIO_BTC_TAG).assertTextEquals("0.00000000 BTC")
        openTab(R.string.nav_history)
        waitForTag(HISTORY_EMPTY_TAG)
    }

    private companion object {
        const val TIMEOUT = 10_000L
    }
}
