package com.civdevops.binancedemo.domain.market

/**
 * Offline copy of the chart candles per interval (spec §8.2 `candle_cache`). It keeps at most
 * [BINANCE_CHART_MAX_CACHED_CANDLES] per interval, the newest ones.
 */
interface CandleCache {
    /** Cached candles for [interval], oldest first. */
    suspend fun load(interval: CandleInterval): List<Candle>

    /** Inserts or replaces [candles] by open time, then trims the interval to the newest maximum. */
    suspend fun save(interval: CandleInterval, candles: List<Candle>)
}
