package com.civdevops.binancedemo.domain.portfolio

import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §6.13 calculator cases. Times are minutes from T0; candles are 15 minutes. */
class PortfolioHistoryCalculatorTest {

    private val seed = Usd.parse("10000.00")

    private fun at(minutes: Int) = T0 + minutes * MINUTE

    private fun candle(startMinute: Int, open: String, close: String) = Candle(
        openTime = at(startMinute),
        open = Price.parse(open),
        high = Price.parse(maxOf(open.toBigDecimal(), close.toBigDecimal()).toPlainString()),
        low = Price.parse(minOf(open.toBigDecimal(), close.toBigDecimal()).toPlainString()),
        close = Price.parse(close),
        volume = decimal("1"),
        closeTime = at(startMinute + 15) - 1,
        closed = true,
    )

    @Suppress("LongParameterList")
    private fun trade(
        seq: Long,
        minute: Int,
        side: Side,
        price: String,
        qty: String,
        notional: String,
        usdBefore: String,
        btcBefore: String,
    ): Trade {
        val q = Btc.parse(qty)
        val n = Usd.parse(notional)
        val ub = Usd.parse(usdBefore)
        val bb = Btc.parse(btcBefore)
        return Trade(
            sequence = seq,
            id = "t$seq",
            profileId = "p",
            side = side,
            price = Price.parse(price),
            qty = q,
            notional = n,
            usdBefore = ub,
            usdAfter = if (side == Side.BUY) ub - n else ub + n,
            btcBefore = bb,
            btcAfter = if (side == Side.BUY) bb + q else bb - q,
            walletVersion = seq,
            aggTradeId = seq,
            quoteTime = at(minute),
            executedAt = at(minute),
            clockSynced = true,
        )
    }

    private val buy = trade(1, 20, Side.BUY, "50000.00", "0.02000000", "1000.00", "10000.00", "0")

    private fun values(points: List<ValuePoint>) = points.map { it.value.toPlain() }

    @Test
    fun noTrades_isAFlatSeed() {
        val candles = listOf(candle(0, "50000.00", "51000.00"), candle(15, "51000.00", "49000.00"))

        val points = PortfolioHistoryCalculator.points(seed, emptyList(), candles, at(0), at(30), live = null)

        assertTrue(points.isNotEmpty())
        assertTrue(points.all { it.value == seed })
        assertEquals(Usd.ZERO, PortfolioHistoryCalculator.change(points)?.amount)
    }

    @Test
    fun aBuyThenAPriceRise_raisesTheValue() {
        val candles = listOf(candle(15, "50000.00", "50000.00"), candle(30, "50000.00", "55000.00"))

        val points = PortfolioHistoryCalculator.points(seed, listOf(buy), candles, at(15), at(45), live = null)

        // Start 10,000 → trade point 10,000 at 50,000 → 9,000 + 0.02 × 55,000 = 10,100.
        assertEquals("10000.00", values(points).first())
        assertEquals("10100.00", values(points).last())
        val change = PortfolioHistoryCalculator.change(points)!!
        assertEquals(Usd.parse("100.00"), change.amount)
        assertEquals(decimal("1.00"), change.percent)
        assertTrue(change.isUp)
    }

    @Test
    fun aBuyAndSellInsideOneCandle_bothHaveExactPoints() {
        val sell = trade(2, 25, Side.SELL, "52000.00", "0.02000000", "1040.00", "9000.00", "0.02000000")
        val candles = listOf(candle(15, "50000.00", "60000.00"))

        val points = PortfolioHistoryCalculator.points(seed, listOf(sell, buy), candles, at(15), at(30), live = null)

        assertEquals(listOf(at(15), at(20), at(25), at(30) - 1), points.map { it.time })
        // After the round trip the BTC is gone, so the close at 60,000 does not matter.
        assertEquals(listOf("10000.00", "10000.00", "10040.00", "10040.00"), values(points))
    }

    @Test
    fun tradesBeforeTheRange_setTheStartingHoldings() {
        val candles = listOf(candle(60, "40000.00", "40000.00"))

        val points = PortfolioHistoryCalculator.points(seed, listOf(buy), candles, at(60), at(75), live = null)

        assertEquals(listOf("9800.00", "9800.00"), values(points))
    }

    @Test
    fun aProfileCreatedMidRange_startsAtItsCreation() {
        val now = at(DAY_MINUTES)
        val created = at(DAY_MINUTES - 30)

        assertEquals(created, PortfolioHistoryCalculator.rangeStart(HistoryRange.DAY, created, now))
        assertEquals(
            now - HistoryRange.WEEK.spanMillis!!,
            PortfolioHistoryCalculator.rangeStart(
                HistoryRange.WEEK,
                T0 - 30 * DAY_MINUTES * MINUTE,
                now,
            ),
        )
        assertEquals(created, PortfolioHistoryCalculator.rangeStart(HistoryRange.ALL, created, now))

        val candles =
            listOf(candle(DAY_MINUTES - 45, "50000.00", "50000.00"), candle(DAY_MINUTES - 30, "50000.00", "50000.00"))
        val points = PortfolioHistoryCalculator.points(seed, emptyList(), candles, created, now, live = null)
        assertEquals(created, points.first().time)
    }

    @Test
    fun noCandles_andNoLivePrice_isEmpty_butTradesStillShow() {
        assertTrue(PortfolioHistoryCalculator.points(seed, emptyList(), emptyList(), at(0), at(60), null).isEmpty())
        val onlyTrade = PortfolioHistoryCalculator.points(seed, listOf(buy), emptyList(), at(0), at(60), null)
        assertEquals(listOf(at(20)), onlyTrade.map { it.time })
        assertNull(PortfolioHistoryCalculator.change(onlyTrade))
    }

    @Test
    fun theLiveQuote_isTheLastPoint() {
        val candles = listOf(candle(15, "50000.00", "50000.00"))

        val points = PortfolioHistoryCalculator.points(
            seed,
            listOf(buy),
            candles,
            at(15),
            now = at(29),
            live = Price.parse("45000.00"),
        )

        assertEquals(at(29), points.last().time)
        assertEquals("9900.00", points.last().value.toPlain())
        assertFalse(PortfolioHistoryCalculator.change(points)!!.isUp)
    }

    @Test
    fun everyTradePoint_matchesTheLedgerReplay() {
        val sell = trade(2, 40, Side.SELL, "53000.00", "0.01000000", "530.00", "9000.00", "0.02000000")
        val candles = (0..5).map { candle(it * 15, "50000.00", "51000.00") }

        val points = PortfolioHistoryCalculator.points(seed, listOf(buy, sell), candles, at(0), at(90), null)

        listOf(buy, sell).forEach { t ->
            val expected = Valuation.totalUsd(Wallet("p", t.usdAfter, t.btcAfter, 0), t.price)
            assertTrue(points.any { it.time == t.executedAt && it.value == expected })
        }
    }

    @Test
    fun aZeroStart_hasNoPercent() {
        val points = listOf(ValuePoint(1, Usd.ZERO), ValuePoint(2, Usd.parse("5.00")))

        assertNull(PortfolioHistoryCalculator.change(points)?.percent)
    }

    private companion object {
        const val MINUTE = 60_000L
        const val DAY_MINUTES = 24 * 60
        const val T0 = 1_764_460_800_000L
    }
}
