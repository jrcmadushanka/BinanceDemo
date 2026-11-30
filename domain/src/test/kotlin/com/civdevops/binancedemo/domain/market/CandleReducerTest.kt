package com.civdevops.binancedemo.domain.market

import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.decimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class CandleReducerTest {

    private val minute = CandleInterval.ONE_MINUTE.millis
    private val t0 = 1_764_500_040_000L // a minute boundary

    private fun candle(index: Int, close: String = "65000.00", closed: Boolean = true) = Candle(
        openTime = t0 + index * minute,
        open = Price.parse("65000.00"),
        high = Price.parse("65100.00"),
        low = Price.parse("64900.00"),
        close = Price.parse(close),
        volume = decimal("1.5"),
        closeTime = t0 + (index + 1) * minute - 1,
        closed = closed,
    )

    // --- apply (live WebSocket kline) ---

    @Test
    fun apply_toEmptyList_startsTheSeries() {
        assertEquals(
            listOf(candle(0, closed = false)),
            CandleReducer.apply(emptyList(), candle(0, closed = false), maxSize = 10),
        )
    }

    @Test
    fun apply_sameOpenTimeAsLast_replacesIt() {
        val series = listOf(candle(0), candle(1, close = "65000.00", closed = false))
        val update = candle(1, close = "65050.00", closed = false)
        assertEquals(listOf(candle(0), update), CandleReducer.apply(series, update, maxSize = 10))
    }

    @Test
    fun apply_newerOpenTime_appends() {
        val series = listOf(candle(0), candle(1))
        assertEquals(listOf(candle(0), candle(1), candle(2)), CandleReducer.apply(series, candle(2), maxSize = 10))
    }

    @Test
    fun apply_olderOpenTime_isIgnored() {
        val series = listOf(candle(0), candle(1), candle(2))
        assertSame(series, CandleReducer.apply(series, candle(1, close = "1.00"), maxSize = 10))
        assertSame(series, CandleReducer.apply(series, candle(-5), maxSize = 10))
    }

    @Test
    fun apply_beyondMax_trimsTheOldest() {
        val series = listOf(candle(0), candle(1), candle(2))
        assertEquals(listOf(candle(1), candle(2), candle(3)), CandleReducer.apply(series, candle(3), maxSize = 3))
    }

    // --- merge (REST backfill) ---

    @Test
    fun merge_fillsTheGap_inOpenTimeOrder() {
        val existing = listOf(candle(0), candle(4, closed = false))
        val rest = listOf(candle(3), candle(1), candle(2))
        assertEquals(
            listOf(candle(0), candle(1), candle(2), candle(3), candle(4, closed = false)),
            CandleReducer.merge(existing, rest, maxSize = 10),
        )
    }

    @Test
    fun merge_restWinsForClosedCandles() {
        val existing = listOf(candle(0, close = "64000.00", closed = false))
        val rest = listOf(candle(0, close = "64123.45", closed = true))
        assertEquals(rest, CandleReducer.merge(existing, rest, maxSize = 10))
    }

    @Test
    fun merge_openRestCandle_doesNotReplaceTheLiveOne() {
        val live = candle(5, close = "65500.00", closed = false)
        val staleRest = candle(5, close = "65400.00", closed = false)
        assertEquals(listOf(live), CandleReducer.merge(listOf(live), listOf(staleRest), maxSize = 10))
    }

    @Test
    fun merge_openRestCandle_isAddedWhenMissing() {
        val rest = candle(2, closed = false)
        assertEquals(listOf(candle(1), rest), CandleReducer.merge(listOf(candle(1)), listOf(rest), maxSize = 10))
    }

    @Test
    fun merge_trimsToMax_keepingTheNewest() {
        val existing = listOf(candle(0), candle(1))
        val rest = listOf(candle(2), candle(3))
        assertEquals(listOf(candle(2), candle(3)), CandleReducer.merge(existing, rest, maxSize = 2))
    }

    // --- gap detection ---

    @Test
    fun backfillStart_isNull_whenWithinOneInterval() {
        val series = listOf(candle(0), candle(1))
        assertNull(
            CandleReducer.backfillStartTime(series, nowMillis = candle(1).openTime + minute, CandleInterval.ONE_MINUTE),
        )
    }

    @Test
    fun backfillStart_isTheLastOpenTime_whenMoreThanOneIntervalPassed() {
        val series = listOf(candle(0), candle(1))
        assertEquals(
            candle(1).openTime,
            CandleReducer.backfillStartTime(
                series,
                nowMillis = candle(1).openTime + minute + 1,
                CandleInterval.ONE_MINUTE,
            ),
        )
    }

    @Test
    fun backfillStart_isNull_forAnEmptySeries() {
        assertNull(CandleReducer.backfillStartTime(emptyList(), nowMillis = t0, CandleInterval.ONE_MINUTE))
    }

    @Test
    fun intervals_matchBinanceCodesAndDurations() {
        assertEquals(listOf("1m", "15m", "1h", "4h", "1d"), CandleInterval.entries.map { it.code })
        assertEquals(
            listOf(60_000L, 900_000L, 3_600_000L, 14_400_000L, 86_400_000L),
            CandleInterval.entries.map { it.millis },
        )
    }
}
