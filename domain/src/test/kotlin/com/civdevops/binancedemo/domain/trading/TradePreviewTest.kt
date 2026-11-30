package com.civdevops.binancedemo.domain.trading

import com.civdevops.binancedemo.domain.money.AmountParse
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TradePreviewTest {

    private val wallet = Wallet("p", Usd.parse("10000.00"), Btc.parse("0.5"), 0)
    private val quote = Quote(Price.parse("65210.45"), 1, 1, receivedElapsed = 1_000)
    private val rules = TradingRules()

    @Suppress("LongParameterList")
    private fun preview(
        side: Side = Side.BUY,
        input: AmountParse = AmountParse.Valid(decimal("1000.00")),
        w: Wallet? = wallet,
        q: Quote? = quote,
        r: TradingRules = rules,
        now: Long = 1_000,
    ) = TradePreview.of(w, q, side, input, r, now)

    @Test
    fun aValidBuy_estimatesWithTheEngine() {
        val estimate = preview() as TradePreview.Estimate

        assertEquals(Btc.parse("0.01533496"), estimate.fill.qty)
        assertEquals(Usd.parse("1000.00"), estimate.fill.notional)
    }

    @Test
    fun aValidSell_estimatesTheProceeds() {
        val estimate = preview(Side.SELL, AmountParse.Valid(decimal("0.10000000"))) as TradePreview.Estimate

        assertEquals(Usd.parse("6521.04"), estimate.fill.notional)
    }

    @Test
    fun amountProblems_areInvalid() {
        assertEquals(TradePreview.Empty, preview(input = AmountParse.Empty))
        assertEquals(TradePreview.Invalid(OrderError.InvalidAmount), preview(input = AmountParse.Invalid))
        assertEquals(TradePreview.Invalid(OrderError.InvalidAmount), preview(input = AmountParse.TooManyDecimals(2)))
        assertEquals(
            TradePreview.Invalid(OrderError.InvalidAmount),
            preview(input = AmountParse.Valid(decimal("0.00"))),
        )
        assertEquals(TradePreview.Invalid(OrderError.BelowMinimum), preview(input = AmountParse.Valid(decimal("0.99"))))
        assertEquals(
            TradePreview.Invalid(OrderError.InsufficientUsd),
            preview(input = AmountParse.Valid(decimal("10000.01"))),
        )
        assertEquals(
            TradePreview.Invalid(OrderError.InsufficientBtc),
            preview(Side.SELL, AmountParse.Valid(decimal("0.50000001"))),
        )
    }

    @Test
    fun closedGates_block_evenWithNoAmountYet() {
        assertEquals(TradePreview.Blocked(OrderError.StaleQuote), preview(input = AmountParse.Empty, now = 7_000))
        assertEquals(TradePreview.Blocked(OrderError.NoQuote), preview(q = null))
        assertEquals(
            TradePreview.Blocked(OrderError.TradingDisabled),
            preview(r = TradingRules(tradingEnabled = false)),
        )
        assertEquals(TradePreview.Blocked(OrderError.MarketHalted), preview(r = TradingRules(marketHalted = true)))
        assertEquals(TradePreview.Blocked(OrderError.NoProfile), preview(w = null))
    }

    @Test
    fun priceMoved_isMoreThanHalfAPercent_eitherWay() {
        val review = Price.parse("100.00")

        assertFalse(TradePreview.priceMoved(review, Price.parse("100.50")))
        assertTrue(TradePreview.priceMoved(review, Price.parse("100.51")))
        assertFalse(TradePreview.priceMoved(review, Price.parse("99.50")))
        assertTrue(TradePreview.priceMoved(review, Price.parse("99.49")))
    }
}
