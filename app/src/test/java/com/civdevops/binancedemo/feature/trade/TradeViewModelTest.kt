package com.civdevops.binancedemo.feature.trade

import androidx.lifecycle.SavedStateHandle
import com.civdevops.binancedemo.core.designsystem.format.MoneyFormatter
import com.civdevops.binancedemo.core.testing.MainDispatcherRule
import com.civdevops.binancedemo.core.testing.fakes.FakeMarketFeed
import com.civdevops.binancedemo.core.testing.fakes.InMemoryPortfolio
import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import com.civdevops.binancedemo.domain.integrity.IntegrityMonitor
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.testing.FakeAuthRepository
import com.civdevops.binancedemo.domain.testing.FakeClock
import com.civdevops.binancedemo.domain.testing.InMemorySessionStore
import com.civdevops.binancedemo.domain.testing.InMemoryValuationRepository
import com.civdevops.binancedemo.domain.testing.SequentialIdGenerator
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.trading.MarketHaltTradingRules
import com.civdevops.binancedemo.domain.trading.OrderError
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrderUseCase
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.TradePreview
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Spec §6.6 and §11.1 Trade ViewModel. */
@OptIn(ExperimentalCoroutinesApi::class)
class TradeViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val clock = FakeClock()
    private val feed = FakeMarketFeed(clock)
    private val portfolio = InMemoryPortfolio()
    private val config = StaticConfigRepository()
    private val session =
        SessionManager(
            InMemorySessionStore(),
            portfolio.profiles,
            config,
            SequentialIdGenerator("u"),
            clock,
            FakeAuthRepository(),
        )
    private val rules = MarketHaltTradingRules({ feed.halted.value })
    private val placeOrder =
        PlaceMarketOrderUseCase(
            portfolio.store,
            InMemoryValuationRepository(),
            rules,
            ServerClock(clock, clock),
            clock,
            portfolio.store.sealer,
            IntegrityMonitor(portfolio, portfolio.store.sealer),
        )

    private fun viewModel(saved: SavedStateHandle = SavedStateHandle()) = TradeViewModel(
        saved,
        session,
        portfolio,
        feed,
        rules,
        clock,
        placeOrder,
        SequentialIdGenerator("o"),
        MoneyFormatter(Locale.US),
        { fill -> receipts += fill },
    )

    private val receipts = mutableListOf<com.civdevops.binancedemo.domain.trading.Fill>()

    private suspend fun TestScope.signedInWithPrice(price: String = "65210.45"): TradeViewModel {
        session.startDemo()
        feed.pushPrice(price)
        return viewModel().also { settle() }
    }

    private fun TestScope.settle() {
        advanceTimeBy(300)
        runCurrent()
    }

    @Test
    fun buy_reviewThenConfirm_fillsAtTheCapturedQuote_andShowsAReceipt() = runTest {
        val vm = signedInWithPrice()
        vm.open(Side.BUY)
        vm.onInput("1000")
        settle()

        val estimate = vm.state.value.preview as TradePreview.Estimate
        assertEquals(Btc.parse("0.01533496"), estimate.fill.qty)
        assertTrue(vm.state.value.canReview)

        vm.review()
        settle()
        assertEquals(TradeStep.REVIEW, vm.state.value.step)
        assertEquals(Price.parse("65210.45"), vm.state.value.reviewPrice)

        vm.confirm()
        settle()

        val state = vm.state.value
        assertEquals(TradeStep.DONE, state.step)
        assertEquals("o-1", state.receipt?.orderId)
        assertEquals(Usd.parse("1000.00"), state.receipt?.fill?.notional)
        assertEquals(1, portfolio.store.trades.size)
        assertEquals("o-1", portfolio.store.trades.single().id)
        assertEquals(Usd.parse("9000.00"), state.wallet?.usd)
        assertEquals("one local receipt", listOf(state.receipt?.fill), receipts)
    }

    @Test
    fun aDoubleConfirm_placesOneOrder() = runTest {
        val vm = signedInWithPrice()
        vm.open(Side.BUY)
        vm.onInput("1000")
        settle()
        vm.review()
        settle()

        vm.confirm()
        vm.confirm()
        settle()

        assertEquals(1, portfolio.store.trades.size)
        assertEquals(1, portfolio.store.commits)
        assertEquals("a double confirm sends one receipt", 1, receipts.size)
    }

    @Test
    fun aPriceMoveOverHalfAPercent_asksForASecondConfirm_atTheNewPrice() = runTest {
        val vm = signedInWithPrice("100000.00")
        vm.open(Side.BUY)
        vm.onInput("1000")
        settle()
        vm.review()
        settle()
        feed.pushPrice("100600.00")
        settle()

        vm.confirm()
        settle()

        assertTrue(vm.state.value.priceMoved)
        assertEquals(Price.parse("100600.00"), vm.state.value.reviewPrice)
        assertEquals("nothing placed yet", 0, portfolio.store.trades.size)

        vm.confirm()
        settle()

        assertEquals(Price.parse("100600.00"), portfolio.store.trades.single().price)
    }

    @Test
    fun aSmallPriceMove_confirmsAtOnce_atTheLivePrice() = runTest {
        val vm = signedInWithPrice("100000.00")
        vm.open(Side.BUY)
        vm.onInput("1000")
        settle()
        vm.review()
        settle()
        feed.pushPrice("100400.00")

        vm.confirm()
        settle()

        assertEquals("captured at confirm", Price.parse("100400.00"), portfolio.store.trades.single().price)
    }

    @Test
    fun input_isCleaned_toTheSidesDecimals() = runTest {
        val vm = signedInWithPrice()
        vm.open(Side.BUY)

        vm.onInput(" 1,000.505abc")
        settle()
        assertEquals("1000.50", vm.state.value.input)

        vm.selectSide(Side.SELL)
        vm.onInput("0.123456789")
        settle()
        assertEquals(Side.SELL, vm.state.value.side)
        assertEquals("0.12345678", vm.state.value.input)
    }

    @Test
    fun switchingSide_clearsTheAmount_andMaxFillsTheBalance() = runTest {
        val vm = signedInWithPrice()
        vm.open(Side.BUY)
        vm.max()
        settle()
        assertEquals("10000.00", vm.state.value.input)

        vm.selectSide(Side.SELL)
        settle()
        assertEquals("", vm.state.value.input)
        vm.max()
        settle()
        assertEquals("0.00000000", vm.state.value.input)
        assertEquals(TradePreview.Invalid(OrderError.InvalidAmount), vm.state.value.preview)
    }

    @Test
    fun invalidAmounts_disableReview_withTheirReason() = runTest {
        val vm = signedInWithPrice()
        vm.open(Side.BUY)

        val cases = mapOf(
            "0" to OrderError.InvalidAmount,
            "0.50" to OrderError.BelowMinimum,
            "10000.01" to OrderError.InsufficientUsd,
        )
        cases.forEach { (input, error) ->
            vm.onInput(input)
            settle()
            assertEquals(input, TradePreview.Invalid(error), vm.state.value.preview)
            assertFalse(vm.state.value.canReview)
        }
        vm.onInput("abc")
        settle()
        assertEquals(TradePreview.Empty, vm.state.value.preview)

        vm.review()
        assertEquals(TradeStep.EDIT, vm.state.value.step)
    }

    @Test
    fun aStaleOrHaltedMarket_blocksTrading_withTheReason() = runTest {
        val vm = signedInWithPrice()
        vm.open(Side.BUY)
        vm.onInput("100")

        clock.advance(6_000)
        feed.stale.value = true
        settle()
        assertEquals(TradePreview.Blocked(OrderError.StaleQuote), vm.state.value.preview)

        feed.pushPrice("65000.00")
        feed.halted.value = true
        settle()
        assertEquals(TradePreview.Blocked(OrderError.MarketHalted), vm.state.value.preview)
    }

    @Test
    fun aQuoteThatGoesStaleBeforeConfirm_isRejectedByTheUseCase() = runTest {
        val vm = signedInWithPrice()
        vm.open(Side.BUY)
        vm.onInput("100")
        settle()
        vm.review()
        settle()
        clock.advance(6_000)

        vm.confirm()
        settle()

        assertEquals(OrderError.StaleQuote, vm.state.value.error)
        assertTrue("no receipt for a rejected order", receipts.isEmpty())
        assertEquals(TradeStep.REVIEW, vm.state.value.step)
        assertFalse(vm.state.value.submitting)
        assertEquals(0, portfolio.store.trades.size)
    }

    @Test
    fun signedOut_isBlocked() = runTest {
        feed.pushPrice("65000.00")
        val vm = viewModel()
        vm.open(Side.BUY)
        settle()

        assertEquals(TradePreview.Blocked(OrderError.NoProfile), vm.state.value.preview)
    }

    @Test
    fun afterProcessDeath_theDraftIsBack_butConfirmNeverResumesByItself() = runTest {
        session.startDemo()
        feed.pushPrice("65210.45")
        val saved = SavedStateHandle()
        val first = viewModel(saved)
        first.open(Side.BUY)
        first.onInput("250")
        settle()
        first.review()
        settle()

        val restored = viewModel(SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) }))
        settle()

        assertEquals(TradeStep.REVIEW, restored.state.value.step)
        assertEquals("250", restored.state.value.input)
        assertFalse(restored.state.value.submitting)
        assertEquals("nothing was placed", 0, portfolio.store.trades.size)

        restored.confirm()
        settle()
        assertEquals("the same order id as the sheet that opened", "o-1", portfolio.store.trades.single().id)
    }

    @Test
    fun closeAndBack_resetTheSheet() = runTest {
        val vm = signedInWithPrice()
        vm.open(Side.SELL)
        settle()
        assertTrue(vm.state.value.open)

        vm.back()
        assertEquals(TradeStep.EDIT, vm.state.value.step)
        vm.close()
        settle()

        assertFalse(vm.state.value.open)
        assertNull(vm.state.value.receipt)
    }
}
