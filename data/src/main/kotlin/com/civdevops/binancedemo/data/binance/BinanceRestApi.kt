package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.domain.market.BINANCE_EXCHANGE_INFO_CACHE_SECONDS
import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.market.Ticker24h
import com.civdevops.binancedemo.domain.time.BootCounter
import com.civdevops.binancedemo.domain.time.ClockStore
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.ServerClock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Typed Binance REST calls (spec §7.2), all through [BinanceGateway]. A 2xx body that does not
 * parse becomes [BinanceError.InvalidResponse].
 */
class BinanceRestApi(
    private val gateway: BinanceGateway,
    private val serverClock: ServerClock,
    private val elapsed: ElapsedClock,
    private val clockStore: ClockStore,
    private val bootCounter: BootCounter,
    private val exchangeInfoCacheMs: Long = BINANCE_EXCHANGE_INFO_CACHE_SECONDS * MILLIS_PER_SECOND,
) {
    private val cacheLock = Mutex()
    private var cachedInfo: Pair<ExchangeInfo, Long>? = null

    /** Diagnostics "Test connection" (spec §7.2). */
    suspend fun ping(): BinanceResult<Unit> = gateway.execute(BinanceRequest.ping()).map { }

    /**
     * `/api/v3/time`: the splash probe and the clock sync in one call (spec §7.2, §7.6). The sync is
     * applied to [ServerClock] and saved for the next process on this boot.
     */
    suspend fun syncServerTime(): BinanceResult<Long> {
        val result = gateway.execute(BinanceRequest.time()).parse { BinanceParsers.parseServerTime(it) }
        if (result is BinanceResult.Success) {
            serverClock.onServerTime(
                result.value.parsed,
                result.value.received.sentElapsed,
                result.value.received.receivedElapsed,
            )
            serverClock.snapshot(bootCounter.bootCount())?.let { clockStore.save(it) }
        }
        return result.map { it.parsed }
    }

    /** Restores the last clock sync saved on this boot (spec §7.6). Returns true if it was applied. */
    suspend fun restoreClock(): Boolean = serverClock.restore(clockStore.load(), bootCounter.bootCount())

    /** `ACTION_TIME_CHANGED`: the held sync may be off, so it is marked stale and synced again now. */
    suspend fun resyncClock(): BinanceResult<Long> {
        serverClock.requestResync()
        return syncServerTime()
    }

    /** The latest [limit] candles, or the gap backfill from [startTime] (spec §7.5). */
    suspend fun klines(interval: CandleInterval, limit: Int, startTime: Long? = null): BinanceResult<List<Candle>> =
        gateway.execute(BinanceRequest.klines(interval, limit, startTime))
            .parse { BinanceParsers.parseKlines(it, serverClock.nowMillis()) }
            .map { it.parsed }

    suspend fun ticker24h(): BinanceResult<Ticker24h> =
        gateway.execute(BinanceRequest.ticker24h()).parse { BinanceParsers.parseTicker(it) }.map { it.parsed }

    /**
     * Symbol status and weight limit, cached for [exchangeInfoCacheMs] (spec §7.2). A fresh limit
     * is handed to the gateway's weight tracking.
     */
    suspend fun exchangeInfo(): BinanceResult<ExchangeInfo> {
        val now = elapsed.elapsedMillis()
        cacheLock.withLock { cachedInfo }?.let { (info, at) ->
            if (now - at < exchangeInfoCacheMs) return BinanceResult.Success(info)
        }
        val result = gateway.execute(BinanceRequest.exchangeInfo()).parse { BinanceParsers.parseExchangeInfo(it) }
        if (result is BinanceResult.Success) {
            val info = result.value.parsed
            cacheLock.withLock { cachedInfo = info to now }
            info.weightLimitPerMinute?.let { gateway.setWeightLimit(it) }
        }
        return result.map { it.parsed }
    }

    private data class Parsed<T>(val parsed: T, val received: Received)

    private inline fun <T> BinanceResult<Received>.parse(parser: (String) -> T): BinanceResult<Parsed<T>> =
        when (this) {
            is BinanceResult.Failure -> this

            is BinanceResult.Success -> try {
                BinanceResult.Success(Parsed(parser(value.body), value))
            } catch (_: InvalidResponseException) {
                BinanceResult.Failure(BinanceError.InvalidResponse)
            }
        }

    private inline fun <T, R> BinanceResult<T>.map(transform: (T) -> R): BinanceResult<R> = when (this) {
        is BinanceResult.Failure -> this
        is BinanceResult.Success -> BinanceResult.Success(transform(value))
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
    }
}
