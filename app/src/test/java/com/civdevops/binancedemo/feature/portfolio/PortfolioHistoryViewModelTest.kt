package com.civdevops.binancedemo.feature.portfolio

import com.civdevops.binancedemo.core.testing.MainDispatcherRule
import com.civdevops.binancedemo.domain.config.AppConfig
import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.portfolio.HistoryCandleSource
import com.civdevops.binancedemo.domain.portfolio.HistoryCandles
import com.civdevops.binancedemo.domain.portfolio.HistoryRange
import com.civdevops.binancedemo.domain.trading.OrderRequest
import com.civdevops.binancedemo.domain.trading.PlaceOrderCommand
import com.civdevops.binancedemo.testing.TestGraph
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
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

/** Spec §6.13 ViewModel: ranges, header change, empty state with Retry, cache-only label, scrubbing. */
@OptIn(ExperimentalCoroutinesApi::class)
class PortfolioHistoryViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val g = TestGraph()

    private val requests = mutableListOf<Pair<HistoryRange, Long>>()
    private var result: (Long) -> HistoryCandles = { start -> HistoryCandles(flat(start), false, start) }
    private val source = HistoryCandleSource { range, start, _ ->
        requests += range to start
        result(start)
    }

    private fun flat(start: Long, close: String = "50000.00") = listOf(
        Candle(
            openTime = start,
            open = Price.parse(close),
            high = Price.parse(close),
            low = Price.parse(close),
            close = Price.parse(close),
            volume = decimal("1"),
            closeTime = start + QUARTER - 1,
            closed = true,
        ),
    )

    private fun viewModel() =
        PortfolioHistoryViewModel(g.session, g.portfolio, g.feed, g.config, g.status, source, g.serverClock)

    private fun <T> TestScope.collecting(flow: StateFlow<T>): StateFlow<T> {
        backgroundScope.launch { flow.collect {} }
        settle()
        return flow
    }

    private fun TestScope.settle() {
        advanceTimeBy(300)
        runCurrent()
    }

    private suspend fun buy(usd: String) {
        val profile = g.session.restore()!!
        g.placeOrder(PlaceOrderCommand(profile.id, "o-$usd", OrderRequest.Buy(Usd.parse(usd)), g.feed.quote.value))
    }

    @Test
    fun noTrades_isFlatAtTheSeed() = runTest {
        g.session.startDemo()
        g.clock.advance(HOUR)
        g.feed.pushPrice("50000.00")
        val state = collecting(viewModel().state)

        assertTrue(state.value.enabled)
        assertFalse(state.value.loading)
        assertTrue(state.value.points.all { it.value == Usd.parse("10000.00") })
        assertEquals(Usd.parse("0.00"), state.value.change?.amount)
        assertFalse(state.value.empty)
    }

    @Test
    fun buyThenRise_showsTheGain_andRangeSwitchReloads() = runTest {
        g.session.startDemo()
        val createdAt = g.clock.nowMillis()
        g.clock.advance(10 * MINUTE)
        g.feed.pushPrice("50000.00")
        buy("1000")
        g.clock.advance(50 * MINUTE)
        g.feed.pushPrice("55000.00")
        val vm = viewModel()
        val state = collecting(vm.state)

        // 9,000 USD + 0.02 BTC × 55,000 = 10,100: +100.00 (+1.00 %) since the 10,000 seed.
        assertEquals(Usd.parse("100.00"), state.value.change?.amount)
        assertEquals(decimal("1.00"), state.value.change?.percent)
        assertEquals(HistoryRange.DAY to createdAt, requests.last())

        result = { start -> HistoryCandles(flat(start, "40000.00"), false, start) }
        vm.selectRange(HistoryRange.WEEK)
        settle()

        assertEquals(HistoryRange.WEEK, state.value.range)
        assertEquals(HistoryRange.WEEK to createdAt, requests.last())
        assertEquals(Usd.parse("100.00"), state.value.change?.amount)
    }

    @Test
    fun nothingCached_showsEmpty_andRetryLoadsAgain() = runTest {
        result = { HistoryCandles(emptyList(), cachedOnly = true, updatedAt = null) }
        g.session.startDemo()
        g.feed.pushPrice("50000.00")
        val vm = viewModel()
        val state = collecting(vm.state)
        assertTrue(state.value.empty)
        val before = requests.size

        result = { start -> HistoryCandles(flat(start), false, start) }
        vm.retry()
        settle()

        assertEquals(before + 1, requests.size)
        assertFalse(state.value.empty)
    }

    @Test
    fun cacheOnly_isLabelledWithTheUpdateTime() = runTest {
        result = { start -> HistoryCandles(flat(start), cachedOnly = true, updatedAt = 42L) }
        g.session.startDemo()
        val state = collecting(viewModel().state)

        assertTrue(state.value.cachedOnly)
        assertEquals(42L, state.value.updatedAt)
    }

    @Test
    fun scrubSelectsAPoint_andARangeChangeClearsIt() = runTest {
        g.session.startDemo()
        g.clock.advance(HOUR)
        g.feed.pushPrice("50000.00")
        val vm = viewModel()
        val state = collecting(vm.state)

        vm.scrub(1)
        settle()
        assertEquals(1, state.value.selected)
        vm.scrub(99)
        settle()
        assertNull("out of range is ignored", state.value.selected)
        vm.scrub(0)
        vm.selectRange(HistoryRange.MONTH)
        settle()
        assertNull(state.value.selected)
    }

    @Test
    fun flagOff_hidesTheChart_andLoadsNothing() = runTest {
        g.config.update(AppConfig(enablePortfolioHistoryChart = false))
        g.session.startDemo()
        val state = collecting(viewModel().state)

        assertFalse(state.value.enabled)
        assertTrue(requests.isEmpty())
    }

    private companion object {
        const val MINUTE = 60_000L
        const val QUARTER = 15 * MINUTE
        const val HOUR = 60 * MINUTE
    }
}
