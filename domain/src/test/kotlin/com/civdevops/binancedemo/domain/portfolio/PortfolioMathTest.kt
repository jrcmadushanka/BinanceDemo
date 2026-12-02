package com.civdevops.binancedemo.domain.portfolio

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PortfolioMathTest {

    private val initial = Usd.parse("10000.00")

    private fun trade(side: Side, price: String, qty: String, notional: String, sequence: Long) = Trade(
        sequence = sequence,
        id = "t$sequence",
        profileId = "p",
        side = side,
        price = Price.parse(price),
        qty = Btc.parse(qty),
        notional = Usd.parse(notional),
        usdBefore = Usd.ZERO,
        usdAfter = Usd.ZERO,
        btcBefore = Btc.ZERO,
        btcAfter = Btc.ZERO,
        walletVersion = sequence,
        aggTradeId = sequence,
        quoteTime = 0,
        executedAt = 0,
        clockSynced = true,
    )

    @Test
    fun aFreshProfile_isFlat_allInUsd() {
        val summary = PortfolioMath.summary(
            Wallet("p", initial, Btc.ZERO, 0),
            Price.parse("65000.00"),
            initial,
            emptyList(),
        )

        assertEquals(initial, summary.total)
        assertEquals(Usd.ZERO, summary.pnl)
        assertEquals(decimal("0.00"), summary.pnlPercent)
        assertEquals(Usd.ZERO, summary.btcValue)
        assertEquals(decimal("1.0000"), summary.usdShare)
        assertNull(summary.averageEntry)
    }

    @Test
    fun theBtcValue_roundsDownToTheCent_likeASell() {
        // 0.00012345 × 65,432.10 = 8.0775927... → $8.07, not $8.08.
        val wallet = Wallet("p", Usd.parse("100.00"), Btc.parse("0.00012345"), 1)

        val summary = PortfolioMath.summary(wallet, Price.parse("65432.10"), initial, emptyList())

        assertEquals(Usd.parse("8.07"), summary.btcValue)
        assertEquals(Usd.parse("108.07"), summary.total)
    }

    @Test
    fun aGainOrLoss_isAgainstTheInitialCredit() {
        val wallet = Wallet("p", Usd.parse("9000.00"), Btc.parse("0.02"), 1)

        val up = PortfolioMath.summary(wallet, Price.parse("60000.00"), initial, emptyList())
        assertEquals(Usd.parse("10200.00"), up.total)
        assertEquals(Usd.parse("200.00"), up.pnl)
        assertEquals(decimal("2.00"), up.pnlPercent)
        assertEquals(Usd.parse("1200.00"), up.btcValue)
        assertEquals(decimal("0.8824"), up.usdShare)

        val down = PortfolioMath.summary(wallet, Price.parse("40000.00"), initial, emptyList())
        assertEquals(Usd.parse("-200.00"), down.pnl)
        assertEquals(decimal("-2.00"), down.pnlPercent)
    }

    @Test
    fun withoutAPrice_onlyUsdCounts() {
        val summary = PortfolioMath.summary(
            Wallet("p", Usd.parse("9000.00"), Btc.parse("0.02"), 1),
            null,
            initial,
            emptyList(),
        )

        assertEquals(Usd.parse("9000.00"), summary.total)
        assertNull("no live value for BTC", summary.btcValue.takeIf { summary.priced })
    }

    @Test
    fun averageEntry_usesAverageCost_andSellsKeepIt() {
        val trades = listOf(
            // newest first, same as the repository
            trade(Side.SELL, "70000.00", "0.01", "700.00", 3),
            trade(Side.BUY, "50000.00", "0.02", "1000.00", 2),
            trade(Side.BUY, "60000.00", "0.02", "1200.00", 1),
        )

        val summary = PortfolioMath.summary(
            Wallet("p", initial, Btc.parse("0.03"), 3),
            Price.parse("1.00"),
            initial,
            trades,
        )

        // (1200 + 1000) / 0.04 = 55,000. Selling a quarter shouldn't change the average.
        assertEquals(Price.parse("55000.00"), summary.averageEntry)
    }

    @Test
    fun sellingEverything_clearsTheAverage_andTheNextBuyStartsFresh() {
        val all = listOf(
            trade(Side.SELL, "70000.00", "0.02", "1400.00", 2),
            trade(Side.BUY, "60000.00", "0.02", "1200.00", 1),
        )
        assertNull(PortfolioMath.averageEntry(all))

        val again = listOf(trade(Side.BUY, "50000.00", "0.01", "500.00", 3)) + all
        assertEquals(Price.parse("50000.00"), PortfolioMath.averageEntry(again))
    }

    @Test
    fun aZeroInitialCredit_hasNoPercentage() {
        val summary = PortfolioMath.summary(Wallet("p", Usd.ZERO, Btc.ZERO, 0), null, Usd.ZERO, emptyList())

        assertEquals(decimal("0.00"), summary.pnlPercent)
        assertEquals(decimal("0.0000"), summary.usdShare)
    }
}
