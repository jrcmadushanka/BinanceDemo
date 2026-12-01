package com.civdevops.binancedemo.data.db

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.testing.FakeClock
import com.civdevops.binancedemo.domain.testing.testMonitor
import com.civdevops.binancedemo.domain.testing.testSealer
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.trading.OrderRequest
import com.civdevops.binancedemo.domain.trading.OrderResult
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrderUseCase
import com.civdevops.binancedemo.domain.trading.PlaceOrderCommand
import com.civdevops.binancedemo.domain.trading.Quote
import com.civdevops.binancedemo.domain.trading.TradingRules
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Spec §11.2 persistence 5: write → close → reopen the file-backed database → nothing changed. */
@RunWith(AndroidJUnit4::class)
class RestartTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = FakeClock()
    private val sealer = testSealer()
    private val factory = PlainDatabaseFactory(context, name = "restart-test.db")

    @After
    fun tearDown() {
        context.deleteDatabase("restart-test.db")
    }

    @Test
    fun walletLedgerSnapshotAndCandles_surviveAReopen() = runTest {
        val first = factory.create()
        RoomProfileRepository(first, clock, sealer).createIfAbsent(
            Profile("a", ProfileType.DEMO, "Demo", Usd.parse("10000.00"), createdAt = 1L),
        )
        val placeOrder = PlaceMarketOrderUseCase(
            store = RoomTradeStore(first, clock),
            valuations = RoomValuationRepository(first),
            rules = { TradingRules() },
            serverClock = ServerClock(clock, clock),
            elapsedClock = clock,
            sealer = sealer,
            integrity = testMonitor(sealer),
        )
        val quote = Quote(Price.parse("65210.45"), 42L, 1_764_500_000_000L, clock.elapsedMillis())
        val result = placeOrder(PlaceOrderCommand("a", "o-1", OrderRequest.Buy(Usd.parse("1000")), quote))
        assertTrue(result is OrderResult.Filled)
        val candle = Candle(
            openTime = 60_000L,
            open = Price.parse("1.00"),
            high = Price.parse("2.00"),
            low = Price.parse("0.50"),
            close = Price.parse("1.50"),
            volume = decimal("12.345"),
            closeTime = 119_999L,
            closed = true,
        )
        RoomCandleCache(first).save(CandleInterval.ONE_MINUTE, listOf(candle))
        val walletBefore = RoomPortfolioRepository(first, clock, sealer).observeWallet("a").first()
        val tradesBefore = RoomPortfolioRepository(first, clock, sealer).observeTrades("a").first()
        val snapshotBefore = RoomValuationRepository(first).observe("a").first()
        first.close()

        val reopened = factory.create()
        try {
            val portfolio = RoomPortfolioRepository(reopened, clock, sealer)
            assertEquals(walletBefore, portfolio.observeWallet("a").first())
            assertEquals(tradesBefore, portfolio.observeTrades("a").first())
            assertEquals(snapshotBefore, RoomValuationRepository(reopened).observe("a").first())
            assertEquals(listOf(candle), RoomCandleCache(reopened).load(CandleInterval.ONE_MINUTE))
            assertEquals(1, tradesBefore.size)
        } finally {
            reopened.close()
        }
    }
}
