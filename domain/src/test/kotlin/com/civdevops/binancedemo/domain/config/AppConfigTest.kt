package com.civdevops.binancedemo.domain.config

import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppConfigTest {

    @Test
    fun defaults_haveExpectedValues() {
        val config = AppConfig()

        assertTrue(config.pingBinanceOnStart && config.allowDemoUsers && config.allowEmailLogin)
        assertTrue(config.allowGoogleLogin && config.enableTrading && config.enablePortfolioReset)
        assertEquals(Usd.parse("10000.00"), config.initialDemoCredit)
    }

    @Test
    fun theInitialCredit_isClampedToTheAllowedRange() {
        assertEquals(Usd.parse("100.00"), AppConfig.clampCredit(decimal("5")))
        assertEquals(Usd.parse("1000000.00"), AppConfig.clampCredit(decimal("5000000")))
        assertEquals(Usd.parse("1000.00"), AppConfig.clampCredit(decimal("1000")))
    }

    @Test
    fun aCreditWithCents_isRoundedDown_neverUp() {
        assertEquals(Usd.parse("1234.56"), AppConfig.clampCredit(decimal("1234.567")))
    }

    @Test
    fun aMissingOrNegativeCredit_fallsBackToTheDefault() {
        assertEquals(Usd.parse("10000.00"), AppConfig.clampCredit(null))
        assertEquals(Usd.parse("10000.00"), AppConfig.clampCredit(decimal("-1")))
    }

    @Test
    fun loginOptions_followTheFlags_andTheBuild() {
        val all = AppConfig()

        assertEquals(
            setOf(LoginOption.DEMO),
            LoginOptions.visible(all, emailAvailable = false, googleAvailable = false),
        )
        assertEquals(
            setOf(LoginOption.DEMO, LoginOption.EMAIL, LoginOption.GOOGLE),
            LoginOptions.visible(all, emailAvailable = true, googleAvailable = true),
        )
        assertEquals(
            setOf(LoginOption.EMAIL),
            LoginOptions.visible(
                all.copy(allowDemoUsers = false, allowGoogleLogin = false),
                emailAvailable = true,
                googleAvailable = true,
            ),
        )
    }

    @Test
    fun google_isHidden_whenTheBuildHasNoGoogleClientId_evenWithFirebase() {
        assertEquals(
            setOf(LoginOption.DEMO, LoginOption.EMAIL),
            LoginOptions.visible(AppConfig(), emailAvailable = true, googleAvailable = false),
        )
    }

    @Test
    fun withEveryOptionOff_theDemoIsShownAnyway() {
        val none = AppConfig(allowDemoUsers = false, allowEmailLogin = false, allowGoogleLogin = false)

        assertEquals(setOf(LoginOption.DEMO), LoginOptions.visible(none, emailAvailable = true, googleAvailable = true))
        assertEquals(
            "demo off, no Firebase in this build",
            setOf(LoginOption.DEMO),
            LoginOptions.visible(AppConfig(allowDemoUsers = false), emailAvailable = false, googleAvailable = false),
        )
    }
}
