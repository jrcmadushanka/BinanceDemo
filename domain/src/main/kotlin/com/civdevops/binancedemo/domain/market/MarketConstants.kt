@file:Suppress("MagicNumber")

package com.civdevops.binancedemo.domain.market

/*
 * Internal market constants (spec §6.11). These are engineering decisions, not Remote Config:
 * timeouts, retries and rate-limit values never change at runtime (spec §3 #11).
 */

const val BINANCE_STARTUP_CHECK_TIMEOUT_MS = 3_000L
const val BINANCE_PRICE_STALE_TIMEOUT_MS = 5_000L
const val BINANCE_WS_STALL_TIMEOUT_MS = 20_000L
const val BINANCE_WS_FIRST_QUOTE_TIMEOUT_MS = 10_000L
const val BINANCE_WS_RETRY_INITIAL_DELAY_MS = 1_000L
const val BINANCE_WS_RETRY_MAX_DELAY_MS = 60_000L
const val BINANCE_WS_STABLE_CONNECTION_SECONDS = 30L
const val BINANCE_WS_RENEWAL_MINUTES = 1_410L
const val BINANCE_WS_MAX_ATTEMPTS_PER_5_MINUTES = 20
const val BINANCE_WS_BACKGROUND_GRACE_SECONDS = 5L
const val BINANCE_429_FALLBACK_COOLDOWN_SECONDS = 60L
const val BINANCE_418_FALLBACK_COOLDOWN_SECONDS = 10_800L
const val BINANCE_RATE_LIMIT_SAFETY_PERCENT = 80
const val BINANCE_MAX_CONCURRENT_REST_REQUESTS = 2
const val BINANCE_MAX_TRANSIENT_RETRIES = 2
const val BINANCE_SERVER_TIME_SYNC_INTERVAL_SECONDS = 1_800L
const val BINANCE_EXCHANGE_INFO_CACHE_SECONDS = 3_600L
const val BINANCE_CHART_INITIAL_CANDLE_COUNT = 200
const val BINANCE_CHART_MAX_CACHED_CANDLES = 1_000
const val MARKET_UI_UPDATE_INTERVAL_MS = 250L
const val PRICE_CHANGE_WARN_PERCENT = 0.5

/** Binance's default REQUEST_WEIGHT limit per minute when exchangeInfo has not been read yet (spec §7.4). */
const val BINANCE_DEFAULT_WEIGHT_LIMIT_PER_MINUTE = 6_000

/**
 * Upper bound for a cooldown that keeps doubling after failed probes (spec §7.4 says "double", with
 * no limit). Without a cap, a few failures would pause market data for days.
 */
const val BINANCE_MAX_COOLDOWN_MS = 24L * 60L * 60L * 1_000L

/** Length of the WebSocket attempt-budget window (spec §7.4: attempts per 5 minutes). */
const val BINANCE_WS_ATTEMPT_WINDOW_MS = 5L * 60L * 1_000L
