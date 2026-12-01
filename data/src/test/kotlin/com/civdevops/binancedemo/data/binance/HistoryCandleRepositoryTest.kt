package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.portfolio.HistoryRange
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §6.13 integration cases for the history klines: cache hit, tail refetch, rate limit. */
class HistoryCandleRepositoryTest {

    private val hour = CandleInterval.ONE_HOUR.millis
    private val day = CandleInterval.ONE_DAY.millis

    private data class Call(val interval: CandleInterval, val limit: Int, val startTime: Long)

    private val calls = mutableListOf<Call>()
    private var answer: (Call) -> BinanceResult<List<Candle>> = { call ->
        BinanceResult.Success(candles(call.interval, call.startTime, call.limit))
    }
    private val fetcher = KlinesFetcher { interval, limit, startTime ->
        Call(interval, limit, startTime).also { calls += it }.let(answer)
    }
    private val cache = InMemoryCandleCache()
    private var paused = false

    private val repository = HistoryCandleRepository(fetcher, cache, { paused })

    private fun candle(interval: CandleInterval, openTime: Long) = Candle(
        openTime = openTime,
        open = Price.parse("100.00"),
        high = Price.parse("100.00"),
        low = Price.parse("100.00"),
        close = Price.parse("100.00"),
        volume = decimal("1"),
        closeTime = openTime + interval.millis - 1,
        closed = true,
    )

    private fun candles(interval: CandleInterval, from: Long, count: Int) =
        (0 until count).map { candle(interval, from + it * interval.millis) }

    @Test
    fun `empty cache fetches the whole range from the aligned start`() = runTest {
        val start = T0 + 7 * MINUTE
        val now = T0 + 2 * hour

        val result = repository.load(HistoryRange.DAY, start, now)

        assertEquals(listOf(Call(CandleInterval.FIFTEEN_MINUTES, 9, T0)), calls)
        assertFalse(result.cachedOnly)
        assertEquals(now, result.updatedAt)
        assertEquals(T0, result.candles.first().openTime)
        assertEquals(9, cache.stored.size)
    }

    @Test
    fun `cache hit inside the interval period sends no request`() = runTest {
        repository.load(HistoryRange.DAY, T0, T0 + hour)
        calls.clear()

        val result = repository.load(HistoryRange.DAY, T0, T0 + hour + 14 * MINUTE)

        assertTrue(calls.isEmpty())
        assertFalse(result.cachedOnly)
        assertEquals(5, result.candles.size)
    }

    @Test
    fun `a stale cache refetches only the tail from the newest cached open time`() = runTest {
        repository.load(HistoryRange.DAY, T0, T0 + hour)
        calls.clear()

        val now = T0 + 3 * hour
        val result = repository.load(HistoryRange.DAY, T0, now)

        val newest = T0 + hour
        assertEquals(listOf(Call(CandleInterval.FIFTEEN_MINUTES, 9, newest)), calls)
        assertEquals(13, result.candles.size)
        assertEquals(T0, result.candles.first().openTime)
    }

    @Test
    fun `a cache from the previous process with a recent tail refetches only the tail`() = runTest {
        cache.save(CandleInterval.ONE_HOUR, candles(CandleInterval.ONE_HOUR, T0, 10))

        repository.load(HistoryRange.WEEK, T0 + hour, T0 + 12 * hour)

        assertEquals(listOf(Call(CandleInterval.ONE_HOUR, 4, T0 + 9 * hour)), calls)
    }

    @Test
    fun `a cache that does not reach back to the start fetches the whole range`() = runTest {
        cache.save(CandleInterval.ONE_HOUR, candles(CandleInterval.ONE_HOUR, T0 + 5 * hour, 3))

        repository.load(HistoryRange.WEEK, T0, T0 + 9 * hour)

        assertEquals(listOf(Call(CandleInterval.ONE_HOUR, 10, T0)), calls)
    }

    @Test
    fun `a cache that ends before the range starts fetches the whole range`() = runTest {
        cache.save(CandleInterval.ONE_HOUR, candles(CandleInterval.ONE_HOUR, T0 - 30 * day, 3))

        repository.load(HistoryRange.WEEK, T0, T0 + 2 * hour)

        assertEquals(listOf(Call(CandleInterval.ONE_HOUR, 3, T0)), calls)
    }

    @Test
    fun `rate limited renders from the cache with zero requests`() = runTest {
        cache.save(CandleInterval.FIFTEEN_MINUTES, candles(CandleInterval.FIFTEEN_MINUTES, T0, 4))
        paused = true

        val result = repository.load(HistoryRange.DAY, T0, T0 + 3 * hour)

        assertTrue(calls.isEmpty())
        assertTrue(result.cachedOnly)
        assertEquals(4, result.candles.size)
        assertEquals(T0 + hour - 1, result.updatedAt)
    }

    @Test
    fun `a failed request falls back to the cache, marked cached only`() = runTest {
        answer = { BinanceResult.Failure(BinanceError.Offline) }

        val result = repository.load(HistoryRange.DAY, T0, T0 + hour)

        assertEquals(1, calls.size)
        assertTrue(result.cachedOnly)
        assertTrue(result.candles.isEmpty())
        assertNull(result.updatedAt)
    }

    @Test
    fun `the limit never exceeds the Binance maximum`() = runTest {
        repository.load(HistoryRange.ALL, T0 - 2_000 * day, T0)

        assertEquals(BinanceRequest.MAX_KLINES_LIMIT, calls.single().limit)
    }

    private companion object {
        /** A whole day in UTC, so every interval is aligned. */
        const val T0 = 1_764_460_800_000L
        const val MINUTE = 60_000L
    }
}
