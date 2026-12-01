package com.civdevops.binancedemo

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 0 gate: the Hilt graph builds, the splash hands over, and the root screen renders. The
 * activity is launched and closed by the test, like the other UI tests, so no activity outlives it.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class AppLaunchSmokeTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun inject() = hiltRule.inject()

    @After
    fun close() {
        scenario?.close()
    }

    @Test
    fun launch_showsAppNameAndPaperTradingBadge() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val badge = context.getString(R.string.paper_trading_badge)
        composeRule.waitUntil(TIMEOUT_MS) { composeRule.onAllNodes(hasText(badge)).fetchSemanticsNodes().isNotEmpty() }

        composeRule.onNodeWithText(context.getString(R.string.app_name)).assertIsDisplayed()
        composeRule.onNodeWithText(badge).assertIsDisplayed()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
