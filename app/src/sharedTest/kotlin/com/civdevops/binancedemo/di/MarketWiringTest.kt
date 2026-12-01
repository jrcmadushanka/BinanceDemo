package com.civdevops.binancedemo.di

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.civdevops.binancedemo.core.testing.fakes.FakeMarketFeed
import com.civdevops.binancedemo.data.binance.MarketStreamManager
import com.civdevops.binancedemo.domain.config.AppConfig
import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import com.civdevops.binancedemo.domain.market.StreamState
import com.civdevops.binancedemo.domain.startup.LocalStorage
import com.civdevops.binancedemo.domain.trading.TradingRulesProvider
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The assembled market graph: one stream manager per process, started by the application (spec §3 #9). */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class MarketWiringTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject lateinit var manager: MarketStreamManager

    @Inject lateinit var managerAgain: MarketStreamManager

    @Inject lateinit var transports: OfflineTransports

    @Inject lateinit var rules: TradingRulesProvider

    @Inject lateinit var feed: FakeMarketFeed

    @Inject lateinit var config: StaticConfigRepository

    @Inject lateinit var storage: LocalStorage

    /** The stream reads its candle cache from the database, which startup step 1 opens. */
    @Before
    fun inject() {
        hiltRule.inject()
        runBlocking { storage.open() }
    }

    @Test
    fun theStreamManager_isOnePerProcess() {
        assertSame(manager, managerAgain)
    }

    @Test
    fun theStreamCanStart_andOnlyGoesThroughTheTransports() = runBlocking {
        manager.start()

        val state = withTimeout(5_000) { manager.streamState.first { it != StreamState.Idle } }

        assertTrue("left IDLE: $state", state != StreamState.Idle)
        assertTrue(transports.urls.all { it.contains("binance") })
    }

    @Test
    fun theTradingRules_readTheMarketHalt_andTheTradingFlag() = runBlocking {
        assertFalse(rules.current().marketHalted)
        assertTrue(rules.current().tradingEnabled)

        feed.halted.value = true
        config.update(AppConfig(enableTrading = false))

        assertTrue(rules.current().marketHalted)
        assertFalse(rules.current().tradingEnabled)
    }
}
