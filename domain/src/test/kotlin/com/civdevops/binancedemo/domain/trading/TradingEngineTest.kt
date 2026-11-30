package com.civdevops.binancedemo.domain.trading

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.testing.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §11.1 TradingEngine table. Expected values were worked out by hand with Python's decimal
 * module (floor/ceiling quantize), not with the code under test.
 */
class TradingEngineTest {

    private val clock = FakeClock()
    private val rules = TradingRules()

    private fun wallet(usd: String = "10000.00", btc: String = "0", version: Long = 0) =
        Wallet(profileId = "demo-1", usd = Usd.parse(usd), btc = Btc.parse(btc), version = version)

    private fun quote(price: String = "65210.45", receivedElapsed: Long = clock.elapsedMillis()) = Quote(
        price = Price.parse(price),
        aggTradeId = 42L,
        tradeTime = 1_764_500_000_000L,
        receivedElapsed = receivedElapsed,
    )

    private fun buy(spend: String) = OrderRequest.Buy(Usd.parse(spend))

    private fun sell(qty: String) = OrderRequest.Sell(Btc.parse(qty))

    private fun execute(
        wallet: Wallet = wallet(),
        quote: Quote? = quote(),
        request: OrderRequest,
        rules: TradingRules = this.rules,
    ): OrderResult = TradingEngine.execute(wallet, quote, request, clock.elapsedMillis(), rules)

    private fun OrderResult.filled(): Fill =
        (this as? OrderResult.Filled)?.fill ?: throw AssertionError("expected a fill, got $this")

    private fun OrderResult.rejection(): OrderError =
        (this as? OrderResult.Rejected)?.error ?: throw AssertionError("expected a rejection, got $this")

    // --- Buys ---

    @Test
    fun buy1000_at65210_45_qtyRoundedDown_costRoundedUp() {
        val q = quote()
        val fill = execute(quote = q, request = buy("1000")).filled()

        // qty = floor(1000 / 65210.45, 8); raw cost 999.9996423320 rounds UP to 1000.00.
        assertEquals(Side.BUY, fill.side)
        assertEquals(Btc.parse("0.01533496"), fill.qty)
        assertEquals(Usd.parse("1000.00"), fill.notional)
        assertEquals(Price.parse("65210.45"), fill.price)
        assertSame(q, fill.quote)
        assertEquals(wallet(usd = "9000.00", btc = "0.01533496", version = 1), fill.walletAfter)
    }

    @Test
    fun buy_roundingBoundary_costRoundsUpToTheSpend_neverAbove() {
        // Raw cost 250.5497991484 rounds up to exactly the 250.55 spend; it can never exceed it.
        val fill = execute(wallet = wallet(usd = "250.55"), quote = quote("64000.01"), request = buy("250.55")).filled()
        assertEquals(Btc.parse("0.00391484"), fill.qty)
        assertEquals(Usd.parse("250.55"), fill.notional)
        assertEquals(Usd.ZERO, fill.walletAfter.usd)
    }

    @Test
    fun buy_entireUsdBalance_leavesExactlyZero() {
        val fill = execute(request = buy("10000.00")).filled()
        assertEquals(Btc.parse("0.15334965"), fill.qty)
        assertEquals(Usd.parse("10000.00"), fill.notional)
        assertEquals(Usd.ZERO, fill.walletAfter.usd)
        assertEquals("0.00", fill.walletAfter.usd.toPlain())
    }

    @Test
    fun buy_moreThanBalance_isInsufficientUsd() {
        assertEquals(OrderError.InsufficientUsd, execute(request = buy("10000.01")).rejection())
    }

    @Test
    fun buy_zeroOrNegative_isInvalidAmount() {
        assertEquals(OrderError.InvalidAmount, execute(request = buy("0")).rejection())
        assertEquals(OrderError.InvalidAmount, execute(request = buy("-5")).rejection())
    }

    @Test
    fun buy_belowOneDollar_isBelowMinimum() {
        assertEquals(OrderError.BelowMinimum, execute(request = buy("0.99")).rejection())
    }

    @Test
    fun buy_quantityBelowOneSatoshi_isBelowMinimum() {
        // floor(1.00 / 999999999.99, 8) = 0.00000000
        assertEquals(OrderError.BelowMinimum, execute(quote = quote("999999999.99"), request = buy("1.00")).rejection())
    }

    @Test
    fun buy_costRoundingBelowOneDollar_isBelowMinimum() {
        // qty = 0.00000066 at 1,500,000.00 costs 0.99: under the $1.00 minimum notional.
        assertEquals(OrderError.BelowMinimum, execute(quote = quote("1500000.00"), request = buy("1.00")).rejection())
    }

    @Test
    fun maxBuy_isTheWholeUsdBalance_andIsAccepted() {
        val w = wallet(usd = "1234.56")
        val max = TradingEngine.maxBuySpend(w)
        assertEquals(Usd.parse("1234.56"), max)
        val fill = execute(wallet = w, request = OrderRequest.Buy(max)).filled()
        assertTrue(!fill.walletAfter.usd.isNegative)
        assertEquals(OrderError.InsufficientUsd, execute(wallet = w, request = buy("1234.57")).rejection())
    }

    // --- Sells ---

    @Test
    fun sellPart_proceedsRoundedDown() {
        val fill = execute(wallet = wallet(usd = "0", btc = "0.05"), request = sell("0.01")).filled()
        // 0.01 × 65210.45 = 652.1045 rounds DOWN to 652.10.
        assertEquals(Side.SELL, fill.side)
        assertEquals(Usd.parse("652.10"), fill.notional)
        assertEquals(wallet(usd = "652.10", btc = "0.04", version = 1), fill.walletAfter)
    }

    @Test
    fun sellAll_leavesExactlyZeroBtc() {
        val w = wallet(usd = "9000.00", btc = "0.01533496", version = 7)
        val max = TradingEngine.maxSellQty(w)
        assertEquals(Btc.parse("0.01533496"), max)
        val fill = execute(wallet = w, request = OrderRequest.Sell(max)).filled()
        // 999.9996423320 rounds down to 999.99.
        assertEquals(Usd.parse("999.99"), fill.notional)
        assertEquals(wallet(usd = "9999.99", btc = "0", version = 8), fill.walletAfter)
        assertEquals("0.00000000", fill.walletAfter.btc.toPlain())
    }

    @Test
    fun sell_moreThanBalance_isInsufficientBtc() {
        val w = wallet(btc = "0.01")
        assertEquals(OrderError.InsufficientBtc, execute(wallet = w, request = sell("0.01000001")).rejection())
    }

    @Test
    fun sell_zeroOrNegative_isInvalidAmount() {
        val w = wallet(btc = "1")
        assertEquals(OrderError.InvalidAmount, execute(wallet = w, request = sell("0")).rejection())
        assertEquals(OrderError.InvalidAmount, execute(wallet = w, request = sell("-0.1")).rejection())
    }

    @Test
    fun sell_proceedsBelowOneDollar_isBelowMinimum() {
        val w = wallet(btc = "1")
        // 1 satoshi is worth $0.0006521045; 0.00001533 BTC is worth $0.9996761985 → 0.99.
        assertEquals(OrderError.BelowMinimum, execute(wallet = w, request = sell("0.00000001")).rejection())
        assertEquals(OrderError.BelowMinimum, execute(wallet = w, request = sell("0.00001533")).rejection())
    }

    // --- Quote freshness and validity ---

    @Test
    fun quoteExactlyAtTheStaleTimeout_isStillFresh() {
        val q = quote(receivedElapsed = clock.elapsedMillis())
        clock.advance(rules.staleTimeoutMs)
        execute(quote = q, request = buy("100")).filled()
    }

    @Test
    fun quoteOlderThanTheStaleTimeout_isStaleQuote() {
        val q = quote(receivedElapsed = clock.elapsedMillis())
        clock.advance(rules.staleTimeoutMs + 1)
        assertEquals(OrderError.StaleQuote, execute(quote = q, request = buy("100")).rejection())
    }

    @Test
    fun quoteFromTheFuture_isTreatedAsStale() {
        val q = quote(receivedElapsed = clock.elapsedMillis() + 1)
        assertEquals(OrderError.StaleQuote, execute(quote = q, request = buy("100")).rejection())
    }

    @Test
    fun nullQuote_isNoQuote() {
        assertEquals(OrderError.NoQuote, execute(quote = null, request = buy("100")).rejection())
    }

    @Test
    fun nonPositivePrice_isInvalidAmount() {
        assertEquals(OrderError.InvalidAmount, execute(quote = quote("0"), request = buy("100")).rejection())
        assertEquals(OrderError.InvalidAmount, execute(quote = quote("-1.00"), request = buy("100")).rejection())
    }

    // --- Gates (spec §3 #7): first failing gate wins, before any amount check ---

    @Test
    fun tradingDisabled_winsOverEveryOtherProblem() {
        val everythingWrong = TradingRules(tradingEnabled = false, marketHalted = true)
        val result = execute(quote = null, request = buy("0"), rules = everythingWrong)
        assertEquals(OrderError.TradingDisabled, result.rejection())
    }

    @Test
    fun marketHalted_isRejected() {
        val result = execute(request = buy("100"), rules = TradingRules(marketHalted = true))
        assertEquals(OrderError.MarketHalted, result.rejection())
    }

    @Test
    fun integrityLocked_isRejected_evenWithAValidOrder() {
        assertEquals(
            OrderError.IntegrityLocked,
            execute(request = buy("100"), rules = TradingRules(integrityOk = false)).rejection(),
        )
    }

    @Test
    fun gatesAreCheckedBeforeTheQuote() {
        val result = execute(quote = null, request = buy("100"), rules = TradingRules(integrityOk = false))
        assertEquals(OrderError.IntegrityLocked, result.rejection())
    }

    // --- Wallet invariant ---

    @Test(expected = IllegalArgumentException::class)
    fun wallet_rejectsNegativeUsd() {
        wallet(usd = "-0.01")
    }

    @Test(expected = IllegalArgumentException::class)
    fun wallet_rejectsNegativeBtc() {
        wallet(btc = "-0.00000001")
    }

    // --- Ledger replay ---

    @Test
    fun ledgerReplay_matchesTheWalletAfterBuyThenSell() {
        val start = wallet()
        val buyFill = execute(wallet = start, request = buy("1000")).filled()
        val sellFill = execute(wallet = buyFill.walletAfter, request = sell("0.01")).filled()

        val replayed = LedgerReplay.replay(Usd.parse("10000.00"), listOf(buyFill, sellFill))

        assertEquals(LedgerReplay.Balances(sellFill.walletAfter.usd, sellFill.walletAfter.btc), replayed)
        assertEquals(LedgerReplay.Balances(Usd.parse("9652.10"), Btc.parse("0.00533496")), replayed)
    }

    @Test
    fun ledgerReplay_ofNothing_isTheInitialCredit() {
        val replayed = LedgerReplay.replay(Usd.parse("10000.00"), emptyList())
        assertEquals(LedgerReplay.Balances(Usd.parse("10000.00"), Btc.ZERO), replayed)
    }

    @Test
    fun ledgerReplay_thatGoesNegative_isNull() {
        val impossibleSell = object : LedgerEntry {
            override val side = Side.SELL
            override val qty = Btc.parse("0.1")
            override val notional = Usd.parse("6000.00")
        }
        assertNull(LedgerReplay.replay(Usd.parse("10000.00"), listOf(impossibleSell)))

        val impossibleBuy = object : LedgerEntry {
            override val side = Side.BUY
            override val qty = Btc.parse("1")
            override val notional = Usd.parse("10000.01")
        }
        assertNull(LedgerReplay.replay(Usd.parse("10000.00"), listOf(impossibleBuy)))
    }
}
