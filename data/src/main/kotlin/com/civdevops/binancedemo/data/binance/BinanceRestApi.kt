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
 * Binance REST calls, all going through [BinanceGateway]. A 2xx body that doesn't parse becomes
 * [BinanceError.InvalidResponse].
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

    /** For the "Test connection" button in Diagnostics. */
    suspend fun ping(): BinanceResult<Unit> = gateway.execute(BinanceRequest.ping()).map { }

    /**
     * `/api/v3/time`. Used as the splash probe and for the clock sync at the same time. The result
     * goes into [ServerClock] and is saved for the next process on this boot.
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

    /** Restores the clock sync saved earlier on this boot. Returns true if it was used. */
    suspend fun restoreClock(): Boolean = serverClock.restore(clockStore.load(), bootCounter.bootCount())

    /** Device time changed, so our sync might be off. Mark it stale and sync again. */
    suspend fun resyncClock(): BinanceResult<Long> {
        serverClock.requestResync()
        return syncServerTime()
    }

    /** Latest [limit] candles, or a backfill from [startTime]. */
    suspend fun klines(interval: CandleInterval, limit: Int, startTime: Long? = null): BinanceResult<List<Candle>> =
        gateway.execute(BinanceRequest.klines(interval, limit, startTime))
            .parse { BinanceParsers.parseKlines(it, serverClock.nowMillis()) }
            .map { it.parsed }

    suspend fun ticker24h(): BinanceResult<Ticker24h> =
        gateway.execute(BinanceRequest.ticker24h()).parse { BinanceParsers.parseTicker(it) }.map { it.parsed }

    /**
     * Symbol status and weight limit, cached for [exchangeInfoCacheMs]. A new limit gets passed on
     * to the gateway.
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
