package com.civdevops.binancedemo.domain.market

import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.money.Decimal
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.trading.Quote
import kotlinx.coroutines.flow.StateFlow

/** Why the single market WebSocket is not running (spec §7.5). */
enum class SuspendReason { BACKGROUND, OFFLINE, RATE_LIMITED, BANNED, RESTRICTED, SECURITY }

/** The market WebSocket state machine (spec §7.5). The status chip (spec §10) is derived from it. */
sealed interface StreamState {
    data object Idle : StreamState

    data object Connecting : StreamState

    data object Live : StreamState

    /** Waiting to reconnect; [nextAttemptElapsed] is on the monotonic clock. */
    data class Reconnecting(val attempt: Int, val nextAttemptElapsed: Long) : StreamState

    data class Suspended(val reason: SuspendReason) : StreamState
}

/** 24-hour statistics from `@ticker` / `/api/v3/ticker/24hr`. */
data class Ticker24h(val changePercent: Decimal, val high: Price, val low: Price, val volume: Decimal)

/**
 * Live BTC/USD market data. One process-wide implementation owns the single WebSocket (spec §3 #9);
 * screens only collect these flows.
 */
interface MarketRepository {
    /** The latest valid aggTrade price; the engine captures it on confirm (spec §4.3). */
    val quote: StateFlow<Quote?>

    /** 1-minute candles for the chart, oldest first, at most [BINANCE_CHART_MAX_CACHED_CANDLES]. */
    val candles: StateFlow<List<Candle>>

    val ticker: StateFlow<Ticker24h?>

    val streamState: StateFlow<StreamState>

    /** True while the held quote is older than [BINANCE_PRICE_STALE_TIMEOUT_MS]; trading is blocked. */
    val stale: StateFlow<Boolean>

    /** True when exchangeInfo reports the symbol is not `TRADING` (spec §7.2 halt detection). */
    val halted: StateFlow<Boolean>

    /** The global Binance rate-limit state, for "Paused until hh:mm" (spec §7.4, U10). */
    val rateLimit: StateFlow<RateLimitState>

    /**
     * The user asked to try again (chart error state, spec §6.5): skip the remaining backoff wait and
     * reload missing history. It still goes through the gateway, so a cooldown is respected.
     */
    fun retry()
}
