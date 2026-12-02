package com.civdevops.binancedemo.domain.market

/**
 * Offline copy of the chart candles for each interval. Only the newest
 * [BINANCE_CHART_MAX_CACHED_CANDLES] are kept.
 */
interface CandleCache {
    /** Cached candles for [interval], oldest first. */
    suspend fun load(interval: CandleInterval): List<Candle>

    /** Upserts by open time, then trims the interval back down to the max. */
    suspend fun save(interval: CandleInterval, candles: List<Candle>)
}
