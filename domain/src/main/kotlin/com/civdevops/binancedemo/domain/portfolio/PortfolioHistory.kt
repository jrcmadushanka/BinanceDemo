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

/** The chart ranges (spec §6.13): kline interval and candle count per range. [spanMillis] null = since creation. */
enum class HistoryRange(val interval: CandleInterval, val maxCandles: Int, val spanMillis: Long?) {
    DAY(CandleInterval.FIFTEEN_MINUTES, maxCandles = 96, spanMillis = DAY_MS),
    WEEK(CandleInterval.ONE_HOUR, maxCandles = 168, spanMillis = 7 * DAY_MS),
    MONTH(CandleInterval.FOUR_HOURS, maxCandles = 180, spanMillis = 30 * DAY_MS),
    ALL(CandleInterval.ONE_DAY, maxCandles = 1_000, spanMillis = null),
}

/**
 * Candles for a history range (spec §6.13). [cachedOnly] means no fresh data could be fetched (rate
 * limited or offline) and the chart shows "Updated [updatedAt]".
 */
data class HistoryCandles(val candles: List<Candle>, val cachedOnly: Boolean, val updatedAt: Long?)

/** Loads klines for a range through the gateway and the candle cache. Never on the order path. */
fun interface HistoryCandleSource {
    suspend fun load(range: HistoryRange, start: Long, now: Long): HistoryCandles
}

/** The portfolio's value at [time] (epoch ms, server clock). */
data class ValuePoint(val time: Long, val value: Usd)

/** Change from the first to the last point. [percent] is null when the first value is zero. */
data class HistoryChange(val amount: Usd, val percent: Decimal?) {
    val isUp: Boolean get() = !amount.isNegative
}

/**
 * Rebuilds the portfolio value over time (spec §6.13): `value(t) = usd(t) + btc(t) × close(t)`, with
 * holdings from the ledger and closes from klines, so the line is complete even for periods when the
 * app was closed. Values use [Valuation.totalUsd] (BTC part floored to the cent). Pure.
 */
object PortfolioHistoryCalculator {

    /** The range start, clamped to the profile's creation: a young profile shows only its own lifespan. */
    fun rangeStart(range: HistoryRange, createdAt: Long, now: Long): Long =
        range.spanMillis?.let { maxOf(now - it, createdAt) } ?: createdAt

    /**
     * Points from [start] to [now], oldest first:
     * - one at [start] (the open of the candle covering it), with the holdings at that moment;
     * - one per candle close inside the range;
     * - one per trade inside the range, at its own execution price (so it matches the ledger exactly);
     * - the live quote last, if there is one.
     *
     * [trades] may be in any order. [seedUsd] is the profile's initial credit (holdings before any trade).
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

    /** First to last; null with fewer than two points. */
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
        /** Holdings after every trade executed at or before [time]. */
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
