package com.civdevops.binancedemo.domain.market

import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.money.Decimal
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.trading.Quote
import kotlinx.coroutines.flow.StateFlow

/** Why the market WebSocket isn't running. */
enum class SuspendReason { BACKGROUND, OFFLINE, RATE_LIMITED, BANNED, RESTRICTED, SECURITY }

/** States of the market WebSocket. The status chip is worked out from this. */
sealed interface StreamState {
    data object Idle : StreamState

    data object Connecting : StreamState

    data object Live : StreamState

    /** Waiting to reconnect. [nextAttemptElapsed] uses the monotonic clock. */
    data class Reconnecting(val attempt: Int, val nextAttemptElapsed: Long) : StreamState

    data class Suspended(val reason: SuspendReason) : StreamState
}

/** 24h stats from `@ticker` or `/api/v3/ticker/24hr`. */
data class Ticker24h(val changePercent: Decimal, val high: Price, val low: Price, val volume: Decimal)

/**
 * Live BTC/USD data. There's one instance for the whole app and it owns the only WebSocket. Screens
 * just collect these flows.
 */
interface MarketRepository {
    /** Latest valid aggTrade price. The order grabs this once when the user confirms. */
    val quote: StateFlow<Quote?>

    /** 1 minute candles for the chart, oldest first, max [BINANCE_CHART_MAX_CACHED_CANDLES]. */
    val candles: StateFlow<List<Candle>>

    val ticker: StateFlow<Ticker24h?>

    val streamState: StateFlow<StreamState>

    /**
     * True when the quote is older than [BINANCE_PRICE_STALE_TIMEOUT_MS]. Trading is blocked while
     * it's stale.
     */
    val stale: StateFlow<Boolean>

    /** True when exchangeInfo says the symbol isn't `TRADING`. */
    val halted: StateFlow<Boolean>

    /** Binance rate limit state, used for the "Paused until hh:mm" text. */
    val rateLimit: StateFlow<RateLimitState>

    /**
     * User tapped retry on the chart: skip the rest of the backoff and reload missing history. It
     * still goes through the gateway so an active cooldown is still respected.
     */
    fun retry()
}
