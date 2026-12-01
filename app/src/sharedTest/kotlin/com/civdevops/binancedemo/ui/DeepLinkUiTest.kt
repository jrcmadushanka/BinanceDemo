package com.civdevops.binancedemo.ui

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.civdevops.binancedemo.MainActivity
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.feature.auth.LOGIN_DEMO_TAG
import com.civdevops.binancedemo.feature.history.HISTORY_EMPTY_TAG
import com.civdevops.binancedemo.feature.home.HOME_TOTAL_TAG
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec §11.3 U17: a notification deep link opens behind the auth gate; an unknown route goes Home.
 * The launcher activity is exported, so the route extra is treated as untrusted input.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class DeepLinkUiTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun inject() = hiltRule.inject()

    @After
    fun close() {
        scenario?.close()
    }

    private fun intent(route: String?) = Intent(context, MainActivity::class.java).apply {
        if (route != null) putExtra(MainActivity.EXTRA_ROUTE, route)
    }

    private fun exists(tag: String) =
        composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitForTag(tag: String) = composeRule.waitUntil(TIMEOUT) { exists(tag) }

    private fun signInDemo() {
        waitForTag(LOGIN_DEMO_TAG)
        composeRule.onNodeWithTag(LOGIN_DEMO_TAG).performClick()
    }

    @Test
    fun u17_aHistoryLink_waitsForSignIn_thenOpensHistory() {
        scenario = ActivityScenario.launch(intent("history"))

        signInDemo()

        waitForTag(HISTORY_EMPTY_TAG)
    }

    @Test
    fun u17_anUnknownRoute_goesHome() {
        scenario = ActivityScenario.launch(intent("settings/../../trade?buy=1"))

        signInDemo()

        waitForTag(HOME_TOTAL_TAG)
        check(!exists(HISTORY_EMPTY_TAG))
    }

    @Test
    fun u17_aTapWhileOpen_isHandledByOnNewIntent() {
        scenario = ActivityScenario.launch(intent(null))
        signInDemo()
        waitForTag(HOME_TOTAL_TAG)
        composeRule.onNodeWithText(context.getString(R.string.nav_market)).performClick()

        // What the system does for a tap on a notification while the activity is on top.
        scenario?.onActivity { activity ->
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, intent("history"))
        }

        waitForTag(HISTORY_EMPTY_TAG)
    }

    private companion object {
        const val TIMEOUT = 10_000L
    }
}
