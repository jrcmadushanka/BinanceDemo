package com.civdevops.binancedemo.domain.trading

import com.civdevops.binancedemo.domain.market.BINANCE_PRICE_STALE_TIMEOUT_MS
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd

enum class Side { BUY, SELL }

/**
 * The execution price, captured once when the user confirms (spec §3 #6). The ledger stores the same
 * quote.
 *
 * @param aggTradeId Binance aggregate trade id (`a`), monotonic per symbol.
 * @param tradeTime Binance trade time (`T`), epoch ms on the server clock.
 * @param receivedElapsed when the app received it, on the monotonic clock (for staleness).
 */
data class Quote(val price: Price, val aggTradeId: Long, val tradeTime: Long, val receivedElapsed: Long)

/** A profile's balances. Never negative (spec §3 #4). [version] increments on every change. */
data class Wallet(val profileId: String, val usd: Usd, val btc: Btc, val version: Long) {
    init {
        require(!usd.isNegative) { "USD balance must not be negative" }
        require(!btc.isNegative) { "BTC balance must not be negative" }
    }
}

/** A market order. Buy is a USD amount to spend; sell is a BTC quantity (spec §6.6). */
sealed interface OrderRequest {
    data class Buy(val spend: Usd) : OrderRequest

    data class Sell(val qty: Btc) : OrderRequest
}

/** The movement one executed trade applies to a wallet. Used to replay the ledger (spec §9.4). */
interface LedgerEntry {
    val side: Side
    val qty: Btc
    val notional: Usd
}

/** An executed order. [notional] is the USD paid (buy) or received (sell). */
data class Fill(
    override val side: Side,
    val price: Price,
    override val qty: Btc,
    override val notional: Usd,
    val walletAfter: Wallet,
    val quote: Quote,
) : LedgerEntry

/** Why an order was refused (spec §8.1). The UI maps each one to a message. */
sealed interface OrderError {
    data object StaleQuote : OrderError
    data object NoQuote : OrderError
    data object InsufficientUsd : OrderError
    data object InsufficientBtc : OrderError
    data object BelowMinimum : OrderError
    data object InvalidAmount : OrderError
    data object TradingDisabled : OrderError
    data object MarketHalted : OrderError
    data object IntegrityLocked : OrderError

    /** No signed-in profile, or its wallet does not exist (spec §3 #7, first gate). */
    data object NoProfile : OrderError
    data object Persistence : OrderError
}

sealed interface OrderResult {
    data class Filled(val fill: Fill) : OrderResult

    data class Rejected(val error: OrderError) : OrderResult
}

/**
 * Trade gates evaluated by the engine (spec §3 #7). The caller (the `PlaceMarketOrder` use case) is
 * responsible for "a profile is signed in" and for loading the wallet inside the DB transaction.
 */
data class TradingRules(
    val tradingEnabled: Boolean = true,
    val marketHalted: Boolean = false,
    val integrityOk: Boolean = true,
    val staleTimeoutMs: Long = BINANCE_PRICE_STALE_TIMEOUT_MS,
)

/** Minimum order value, $1.00 (spec §3 #4). */
val MIN_NOTIONAL: Usd = Usd.parse("1.00")
