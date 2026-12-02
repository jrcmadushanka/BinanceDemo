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

/** Candle list helpers. Lists are sorted by [Candle.openTime], oldest first. */
object CandleReducer {

    /**
     * Applies a live kline. Same open time as the last candle replaces it, a newer one gets
     * appended (and the oldest dropped past [maxSize]), an older one is ignored.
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
     * Merges a page from REST by open time. REST wins for closed candles, but an open REST candle
     * doesn't overwrite the live one we already have.
     */
    fun merge(existing: List<Candle>, rest: List<Candle>, maxSize: Int): List<Candle> {
        val byOpenTime = existing.associateByTo(LinkedHashMap()) { it.openTime }
        for (candle in rest) {
            if (candle.closed || candle.openTime !in byOpenTime) byOpenTime[candle.openTime] = candle
        }
        return byOpenTime.values.sortedBy { it.openTime }.takeLast(maxSize)
    }

    /**
     * Used after a reconnect or coming back from background. If more than one interval passed since
     * the last candle opened, returns the `startTime` to backfill from (the last open time).
     * Otherwise null.
     */
    fun backfillStartTime(candles: List<Candle>, nowMillis: Long, interval: CandleInterval): Long? {
        val lastOpen = candles.lastOrNull()?.openTime ?: return null
        return lastOpen.takeIf { nowMillis - it > interval.millis }
    }
}
