package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.domain.market.BINANCE_CHART_MAX_CACHED_CANDLES
import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.CandleCache
import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.market.CandleReducer
import com.civdevops.binancedemo.domain.portfolio.HistoryCandleSource
import com.civdevops.binancedemo.domain.portfolio.HistoryCandles
import com.civdevops.binancedemo.domain.portfolio.HistoryRange
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One klines call with `interval`, `limit` and `startTime`. Goes through `BinanceGateway`. */
fun interface KlinesFetcher {
    suspend fun fetch(interval: CandleInterval, limit: Int, startTime: Long): BinanceResult<List<Candle>>
}

/**
 * Klines for the portfolio history chart, cached per interval in `candle_cache`.
 *
 * - If the cache is fresh enough for the interval we don't make a request.
 * - Otherwise we only fetch the missing tail (from the newest cached candle), or the whole range if
 *   the cache doesn't go back far enough.
 * - When rate limited ([paused]) or the call fails we just use the cache and mark it
 *   [HistoryCandles.cachedOnly]. No requests at all while paused.
 */
class HistoryCandleRepository(
    private val fetcher: KlinesFetcher,
    private val cache: CandleCache,
    private val paused: () -> Boolean,
) : HistoryCandleSource {

    private val mutex = Mutex()
    private val lastFetch = mutableMapOf<CandleInterval, Long>()

    override suspend fun load(range: HistoryRange, start: Long, now: Long): HistoryCandles = mutex.withLock {
        val interval = range.interval
        val cached = cache.load(interval)
        // Cache is only useful if it reaches the start and its newest candle is inside the range.
        val covers = cached.isNotEmpty() && cached.first().openTime <= start && cached.last().closeTime >= start
        val fetchedAt = lastFetch[interval]
        val fresh = fetchedAt != null && now - fetchedAt < interval.millis
        when {
            covers && fresh -> HistoryCandles(cached.inRange(start), cachedOnly = false, updatedAt = fetchedAt)
            paused() -> cachedOnly(cached, start, fetchedAt)
            else -> fetch(interval, cached, covers, start, now)
        }
    }

    @Suppress("LongParameterList")
    private suspend fun fetch(
        interval: CandleInterval,
        cached: List<Candle>,
        covers: Boolean,
        start: Long,
        now: Long,
    ): HistoryCandles {
        val from = if (covers) cached.last().openTime else start - start % interval.millis
        val needed = ((now - from) / interval.millis + 1).toInt()
        val limit = needed.coerceIn(1, BinanceRequest.MAX_KLINES_LIMIT)
        return when (val result = fetcher.fetch(interval, limit, from)) {
            is BinanceResult.Success -> {
                cache.save(interval, result.value)
                lastFetch[interval] = now
                val merged = CandleReducer.merge(cached, result.value, BINANCE_CHART_MAX_CACHED_CANDLES)
                HistoryCandles(merged.inRange(start), cachedOnly = false, updatedAt = now)
            }

            is BinanceResult.Failure -> cachedOnly(cached, start, lastFetch[interval])
        }
    }

    /** Cache only. "Updated" is the last fetch in this process, or the newest cached close. */
    private fun cachedOnly(cached: List<Candle>, start: Long, fetchedAt: Long?) = HistoryCandles(
        cached.inRange(start),
        cachedOnly = true,
        updatedAt = fetchedAt ?: cached.lastOrNull()?.closeTime,
    )

    private fun List<Candle>.inRange(start: Long) = filter { it.closeTime >= start }
}
