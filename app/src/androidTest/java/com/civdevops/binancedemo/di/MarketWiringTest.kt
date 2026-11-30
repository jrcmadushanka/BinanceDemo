package com.civdevops.binancedemo.di

import com.civdevops.binancedemo.data.binance.MarketStreamManager
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.market.StreamState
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

/** The assembled market graph: one stream manager per process, started by the application (spec §3 #9). */
@HiltAndroidTest
class MarketWiringTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject lateinit var market: MarketRepository

    @Inject lateinit var marketAgain: MarketRepository

    @Inject lateinit var manager: MarketStreamManager

    @Inject lateinit var transports: OfflineTransports

    @Inject lateinit var rules: TradingRulesProvider

    @Before
    fun inject() = hiltRule.inject()

    @Test
    fun theMarketRepository_isTheSingleStreamManager() {
        assertSame(manager, market)
        assertSame(market, marketAgain)
    }

    @Test
    fun theStreamCanStart_andOnlyGoesThroughTheTransports() = runBlocking {
        // The Hilt test application does not run BinanceDemoApplication.onCreate, so start it here.
        manager.start()

        val state = withTimeout(5_000) { market.streamState.first { it != StreamState.Idle } }

        assertTrue("left IDLE: $state", state != StreamState.Idle)
        assertTrue(transports.urls.all { it.contains("binance") })
        assertFalse(rules.current().marketHalted)
    }
}
