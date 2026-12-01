package com.civdevops.binancedemo.di

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.portfolio.ValuationRepository
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.profile.ProfileRepository
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.startup.LocalStorage
import com.civdevops.binancedemo.domain.startup.StorageStatus
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.trading.OrderRequest
import com.civdevops.binancedemo.domain.trading.OrderResult
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrder
import com.civdevops.binancedemo.domain.trading.PlaceOrderCommand
import com.civdevops.binancedemo.domain.trading.PortfolioRepository
import com.civdevops.binancedemo.domain.trading.Quote
import com.civdevops.binancedemo.domain.trading.Wallet
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The assembled graph: the injected use case, repositories and clocks work together on the app's
 * database, and the order use case is one shared instance (one mutex, spec §4.3).
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class PersistenceWiringTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject lateinit var placeMarketOrder: PlaceMarketOrder

    @Inject lateinit var placeMarketOrderAgain: PlaceMarketOrder

    @Inject lateinit var profiles: ProfileRepository

    @Inject lateinit var portfolio: PortfolioRepository

    @Inject lateinit var valuations: ValuationRepository

    @Inject lateinit var elapsedClock: ElapsedClock

    @Inject lateinit var storage: LocalStorage

    /** Startup step 1 opens the database; this test uses the graph without startup, so it opens it. */
    @Before
    fun inject() {
        hiltRule.inject()
        runBlocking { assertEquals(StorageStatus.Ready, storage.open()) }
    }

    @Test
    fun aDemoProfileCanTrade_throughTheInjectedGraph() = runBlocking {
        profiles.createIfAbsent(Profile("demo", ProfileType.DEMO, "Demo", Usd.parse("10000.00"), createdAt = 1L))
        val quote = Quote(Price.parse("65210.45"), 42L, 1_764_500_000_000L, elapsedClock.elapsedMillis())

        val result = placeMarketOrder(PlaceOrderCommand("demo", "o-1", OrderRequest.Buy(Usd.parse("1000")), quote))

        assertTrue("got $result", result is OrderResult.Filled)
        assertEquals(
            Wallet("demo", Usd.parse("9000.00"), Btc.parse("0.01533496"), 1),
            portfolio.observeWallet("demo").first(),
        )
        assertEquals(1, portfolio.observeTrades("demo").first().size)
        assertEquals(Usd.parse("9999.99"), valuations.observe("demo").first()?.totalUsd)
    }

    @Test
    fun theOrderUseCase_isASingleton() {
        assertSame(placeMarketOrder, placeMarketOrderAgain)
    }
}
