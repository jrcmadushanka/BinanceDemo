package com.civdevops.binancedemo.domain.market

import com.civdevops.binancedemo.domain.money.Decimal
import com.civdevops.binancedemo.domain.money.Price

enum class CandleInterval(val code: String, val millis: Long) {
    ONE_MINUTE("1m", 60_000L),
    FIFTEEN_MINUTES("15m", 900_000L),
    ONE_HOUR("1h", 3_600_000L),
    FOUR_HOURS("4h", 14_400_000L),
    ONE_DAY("1d", 86_400_000L),
}

data class Candle(
    val openTime: Long,
    val open: Price,
    val high: Price,
    val low: Price,
    val close: Price,
    val volume: Decimal,
    val closeTime: Long,
    val closed: Boolean,
)

/**
 * Pure candle reconciliation (spec §7.5). Lists are ordered by [Candle.openTime], oldest first.
 */
object CandleReducer {

    /**
     * Applies a live kline: the same open time as the last candle replaces it, a newer one is
     * appended (trimming the oldest beyond [maxSize]), and an older one is ignored.
     */
    fun apply(candles: List<Candle>, update: Candle, maxSize: Int): List<Candle> {
        val last = candles.lastOrNull() ?: return listOf(update)
        return when {
            update.openTime == last.openTime -> candles.dropLast(1) + update
            update.openTime > last.openTime -> (candles + update).takeLast(maxSize)
            else -> candles
        }
    }

    /**
     * Merges a REST page into the series by open time. REST wins for closed candles; an open REST
     * candle never replaces the live one already held.
     */
    fun merge(existing: List<Candle>, rest: List<Candle>, maxSize: Int): List<Candle> {
        val byOpenTime = existing.associateByTo(LinkedHashMap()) { it.openTime }
        for (candle in rest) {
            if (candle.closed || candle.openTime !in byOpenTime) byOpenTime[candle.openTime] = candle
        }
        return byOpenTime.values.sortedBy { it.openTime }.takeLast(maxSize)
    }

    /**
     * After a reconnect or a return from background: if more than one interval has passed since the
     * last candle opened, returns the REST `startTime` for the backfill (the last open time).
     */
    fun backfillStartTime(candles: List<Candle>, nowMillis: Long, interval: CandleInterval): Long? {
        val lastOpen = candles.lastOrNull()?.openTime ?: return null
        return lastOpen.takeIf { nowMillis - it > interval.millis }
    }
}
