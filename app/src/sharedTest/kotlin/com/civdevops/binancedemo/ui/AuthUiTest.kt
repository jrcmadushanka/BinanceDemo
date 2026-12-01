package com.civdevops.binancedemo.ui

import androidx.annotation.StringRes
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.civdevops.binancedemo.MainActivity
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.core.testing.fakes.FakeMarketFeed
import com.civdevops.binancedemo.domain.auth.AuthError
import com.civdevops.binancedemo.domain.config.AppConfig
import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import com.civdevops.binancedemo.domain.testing.FakeAuthRepository
import com.civdevops.binancedemo.feature.auth.LOGIN_DEMO_TAG
import com.civdevops.binancedemo.feature.auth.LOGIN_EMAIL_TAG
import com.civdevops.binancedemo.feature.auth.LOGIN_ERROR_TAG
import com.civdevops.binancedemo.feature.auth.LOGIN_GOOGLE_TAG
import com.civdevops.binancedemo.feature.auth.LOGIN_MODE_TAG
import com.civdevops.binancedemo.feature.auth.LOGIN_PASSWORD_TAG
import com.civdevops.binancedemo.feature.auth.LOGIN_SUBMIT_TAG
import com.civdevops.binancedemo.feature.history.HISTORY_EMPTY_TAG
import com.civdevops.binancedemo.feature.home.HOME_BUY_TAG
import com.civdevops.binancedemo.feature.home.HOME_TOTAL_TAG
import com.civdevops.binancedemo.feature.home.HOME_USD_TAG
import com.civdevops.binancedemo.feature.settings.SIGN_OUT_TAG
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
 * Spec §11.3 U2 (login options by flag), U15 (email form validation and errors) and §1.2 P13 (profile
 * isolation), with Firebase replaced by [FakeAuthRepository]. Runs on Robolectric and on a device.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class AuthUiTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createEmptyComposeRule()

    @Inject lateinit var auth: FakeAuthRepository

    @Inject lateinit var config: StaticConfigRepository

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
        waitForTag(LOGIN_DEMO_TAG)
    }

    private fun text(@StringRes id: Int): String =
        ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

    private fun tag(name: String): SemanticsNodeInteraction = composeRule.onNodeWithTag(name, useUnmergedTree = true)

    private fun exists(name: String): Boolean =
        composeRule.onAllNodesWithTag(name, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitForTag(name: String) = composeRule.waitUntil(TIMEOUT) { exists(name) }

    private fun waitForGone(name: String) = composeRule.waitUntil(TIMEOUT) { !exists(name) }

    private fun waitForText(value: String) = composeRule.waitUntil(TIMEOUT) {
        composeRule.onAllNodes(
            hasText(value, substring = true),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForTagText(name: String, value: String) = composeRule.waitUntil(TIMEOUT) {
        composeRule.onAllNodes(hasTestTag(name) and hasText(value)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun enter(email: String, password: String) {
        tag(LOGIN_EMAIL_TAG).performScrollTo().performTextReplacement(email)
        tag(LOGIN_PASSWORD_TAG).performScrollTo().performTextReplacement(password)
        tag(LOGIN_SUBMIT_TAG).performScrollTo().performClick()
    }

    private fun signOut() {
        composeRule.onNodeWithTag(SETTINGS_BUTTON_TAG).performClick()
        tag(SIGN_OUT_TAG).performScrollTo().performClick()
        waitForTag(LOGIN_DEMO_TAG)
    }

    @Test
    fun u2_everyOptionIsShown_whenTheFlagsAreOn() {
        launch()

        tag(LOGIN_DEMO_TAG).performScrollTo()
        tag(LOGIN_EMAIL_TAG).performScrollTo()
        tag(LOGIN_GOOGLE_TAG).performScrollTo()
    }

    @Test
    fun u2_theFlagsHideOptions_andWithAllOffTheDemoIsStillShown() {
        launch()

        config.update(AppConfig(allowEmailLogin = false))
        waitForGone(LOGIN_EMAIL_TAG)
        tag(LOGIN_GOOGLE_TAG).performScrollTo()

        config.update(AppConfig(allowDemoUsers = false, allowEmailLogin = false, allowGoogleLogin = false))
        waitForGone(LOGIN_GOOGLE_TAG)
        tag(LOGIN_DEMO_TAG).performScrollTo()
    }

    @Test
    fun u15_theFormIsValidated_beforeAnythingIsSent() {
        launch()

        enter("not-an-email", "short")

        waitForText(text(R.string.auth_error_invalid_email))
        waitForText(text(R.string.auth_error_weak_password))
        check(auth.calls.isEmpty()) { "nothing reaches the provider: ${auth.calls}" }
    }

    @Test
    fun u15_providerErrors_areShown_andACorrectPasswordSignsIn() {
        auth.addAccount("alice@example.com", "password1")
        launch()

        enter("alice@example.com", "wrong-password")
        waitForTagText(LOGIN_ERROR_TAG, text(R.string.auth_error_invalid_credentials))

        auth.failNext = AuthError.NETWORK
        enter("alice@example.com", "password1")
        waitForTagText(LOGIN_ERROR_TAG, text(R.string.auth_error_network))

        enter("alice@example.com", "password1")
        waitForTag(HOME_TOTAL_TAG)
    }

    @Test
    fun u15_creatingAnAccount_withATakenEmail_saysSo() {
        auth.addAccount("taken@example.com", "password1")
        launch()

        tag(LOGIN_MODE_TAG).performScrollTo().performClick()
        composeRule.waitUntil(TIMEOUT) {
            composeRule.onAllNodes(hasText(text(R.string.login_create_account))).fetchSemanticsNodes().isNotEmpty()
        }
        enter("taken@example.com", "password2")

        waitForTagText(LOGIN_ERROR_TAG, text(R.string.auth_error_email_in_use))
    }

    @Test
    fun p13_switchingAccounts_neverShowsTheOtherProfilesWallet() {
        auth.addAccount("alice@example.com", "password1")
        auth.addAccount("bob@example.com", "password2")
        launch()

        enter("alice@example.com", "password1")
        waitForTag(HOME_TOTAL_TAG)
        feed.pushPrice("60000.00")
        tag(HOME_BUY_TAG).performScrollTo().performClick()
        waitForTag(TRADE_INPUT_TAG)
        tag(TRADE_INPUT_TAG).performTextInput("1000")
        composeRule.waitUntil(TIMEOUT) { runCatching { tag(TRADE_REVIEW_TAG).assertIsEnabled() }.isSuccess }
        tag(TRADE_REVIEW_TAG).performClick()
        waitForTag(TRADE_CONFIRM_TAG)
        feed.pushPrice("60000.00")
        tag(TRADE_CONFIRM_TAG).performClick()
        waitForTag(TRADE_RECEIPT_TAG)
        tag(TRADE_DONE_TAG).performClick()
        waitForTagText(HOME_USD_TAG, "$9,000.00")

        signOut()
        enter("bob@example.com", "password2")
        waitForTag(HOME_TOTAL_TAG)

        waitForTagText(HOME_USD_TAG, "$10,000.00")
        tag(HOME_USD_TAG).assertTextEquals("$10,000.00")
        composeRule.onNodeWithText(text(R.string.nav_history)).performClick()
        waitForTag(HISTORY_EMPTY_TAG)

        signOut()
        enter("alice@example.com", "password1")
        waitForTagText(HOME_USD_TAG, "$9,000.00")
    }

    private companion object {
        const val TIMEOUT = 10_000L
    }
}
