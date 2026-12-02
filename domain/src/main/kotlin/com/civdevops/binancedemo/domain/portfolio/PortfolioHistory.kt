package com.civdevops.binancedemo.domain.portfolio

import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Decimal
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.money.divideRounded
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet

private const val HOUR_MS = 3_600_000L
private const val DAY_MS = 24 * HOUR_MS

/**
 * Chart ranges with the kline interval and number of candles for each. [spanMillis] null means
 * "since the profile was created".
 */
enum class HistoryRange(val interval: CandleInterval, val maxCandles: Int, val spanMillis: Long?) {
    DAY(CandleInterval.FIFTEEN_MINUTES, maxCandles = 96, spanMillis = DAY_MS),
    WEEK(CandleInterval.ONE_HOUR, maxCandles = 168, spanMillis = 7 * DAY_MS),
    MONTH(CandleInterval.FOUR_HOURS, maxCandles = 180, spanMillis = 30 * DAY_MS),
    ALL(CandleInterval.ONE_DAY, maxCandles = 1_000, spanMillis = null),
}

/**
 * Candles for a range. [cachedOnly] means we couldn't get fresh data (offline or rate limited) so
 * the chart shows "Updated [updatedAt]".
 */
data class HistoryCandles(val candles: List<Candle>, val cachedOnly: Boolean, val updatedAt: Long?)

/** Loads klines for a range via the gateway and the cache. Not used when placing orders. */
fun interface HistoryCandleSource {
    suspend fun load(range: HistoryRange, start: Long, now: Long): HistoryCandles
}

/** Portfolio value at [time] (epoch ms, server time). */
data class ValuePoint(val time: Long, val value: Usd)

/** Change between the first and last point. [percent] is null if the first value is zero. */
data class HistoryChange(val amount: Usd, val percent: Decimal?) {
    val isUp: Boolean get() = !amount.isNegative
}

/**
 * Rebuilds the portfolio value over time: `value(t) = usd(t) + btc(t) × close(t)`. Holdings come
 * from the ledger and prices from klines, so the line has no gaps even for times the app was
 * closed. Uses [Valuation.totalUsd] (BTC part rounded down to the cent).
 */
object PortfolioHistoryCalculator {

    /** Start of the range, but never before the profile was created. */
    fun rangeStart(range: HistoryRange, createdAt: Long, now: Long): Long =
        range.spanMillis?.let { maxOf(now - it, createdAt) } ?: createdAt

    /**
     * Builds the points from [start] to [now], oldest first:
     * - one at [start] (open of the candle that covers it) with the holdings at that time
     * - one for each candle close in the range
     * - one for each trade in the range, at its own price so it lines up with the ledger
     * - the live quote at the end, if we have one
     *
     * [trades] can be in any order. [seedUsd] is the starting credit (holdings before the first
     * trade).
     */
    @Suppress("LongParameterList")
    fun points(
        seedUsd: Usd,
        trades: List<Trade>,
        candles: List<Candle>,
        start: Long,
        now: Long,
        live: Price?,
    ): List<ValuePoint> {
        val ledger = trades.sortedBy { it.sequence }
        val holdings = Holdings(seedUsd, ledger)
        val inRange = candles.filter { it.closeTime >= start && it.openTime <= now }.sortedBy { it.openTime }
        val points = buildList {
            inRange.firstOrNull()?.let { first ->
                val at = maxOf(start, first.openTime)
                add(ValuePoint(at, holdings.valueAt(at, first.open)))
            }
            inRange.forEach { candle ->
                val at = minOf(candle.closeTime, now)
                add(ValuePoint(at, holdings.valueAt(at, candle.close)))
            }
            ledger.filter { it.executedAt in start..now }.forEach { trade ->
                add(ValuePoint(trade.executedAt, Valuation.totalUsd(trade.walletAfter(), trade.price)))
            }
        }.sortedBy { it.time }
        return if (live !=
            null
        ) {
            points.filter { it.time < now } + ValuePoint(now, holdings.valueAt(now, live))
        } else {
            points
        }
    }

    /** First to last point. Null if there are less than two points. */
    fun change(points: List<ValuePoint>): HistoryChange? {
        if (points.size < 2) return null
        val first = points.first().value
        val amount = points.last().value - first
        val percent = if (first.isPositive) {
            amount.value.multiply(HUNDRED).divideRounded(first.value, PERCENT_SCALE)
        } else {
            null
        }
        return HistoryChange(amount, percent)
    }

    private class Holdings(private val seedUsd: Usd, private val ledger: List<Trade>) {
        /** Holdings after all trades up to and including [time]. */
        fun valueAt(time: Long, price: Price): Usd {
            val last = ledger.lastOrNull { it.executedAt <= time }
            val wallet = last?.walletAfter() ?: Wallet(PROFILE, seedUsd, Btc.ZERO, 0)
            return Valuation.totalUsd(wallet, price)
        }
    }

    private fun Trade.walletAfter() = Wallet(PROFILE, usdAfter, btcAfter, walletVersion)

    private const val PROFILE = "history"
    private const val PERCENT_SCALE = 2
    private val HUNDRED = decimal("100")
}
