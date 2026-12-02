package com.civdevops.binancedemo.domain.trading

import com.civdevops.binancedemo.domain.market.BINANCE_PRICE_STALE_TIMEOUT_MS
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd

enum class Side { BUY, SELL }

/**
 * Price for the trade, taken once when the user confirms. The ledger stores the same quote.
 *
 * @param aggTradeId Binance aggregate trade id (`a`), always increasing per symbol. @param
 * tradeTime Binance trade time (`T`), epoch ms on the server clock. @param receivedElapsed when we
 * got it, on the monotonic clock (used for staleness).
 */
data class Quote(val price: Price, val aggTradeId: Long, val tradeTime: Long, val receivedElapsed: Long)

/** Balances for a profile, never negative. [version] goes up on every change. */
data class Wallet(val profileId: String, val usd: Usd, val btc: Btc, val version: Long) {
    init {
        require(!usd.isNegative) { "USD balance must not be negative" }
        require(!btc.isNegative) { "BTC balance must not be negative" }
    }
}

/** A market order. Buy is a USD amount to spend, sell is a BTC quantity. */
sealed interface OrderRequest {
    data class Buy(val spend: Usd) : OrderRequest

    data class Sell(val qty: Btc) : OrderRequest
}

/** How one trade changes a wallet. Used to replay the ledger. */
interface LedgerEntry {
    val side: Side
    val qty: Btc
    val notional: Usd
}

/** A filled order. [notional] is the USD paid (buy) or received (sell). */
data class Fill(
    override val side: Side,
    val price: Price,
    override val qty: Btc,
    override val notional: Usd,
    val walletAfter: Wallet,
    val quote: Quote,
) : LedgerEntry

/** Why an order was rejected. The UI turns each one into a message. */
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

    /** Nobody signed in, or the wallet is missing. This is checked first. */
    data object NoProfile : OrderError
    data object Persistence : OrderError
}

sealed interface OrderResult {
    data class Filled(val fill: Fill) : OrderResult

    data class Rejected(val error: OrderError) : OrderResult
}

/**
 * Trade checks the engine runs. The use case itself handles "someone is signed in" and loading the
 * wallet inside the DB transaction.
 */
data class TradingRules(
    val tradingEnabled: Boolean = true,
    val marketHalted: Boolean = false,
    val integrityOk: Boolean = true,
    val staleTimeoutMs: Long = BINANCE_PRICE_STALE_TIMEOUT_MS,
)

/** Smallest order allowed, $1.00. */
val MIN_NOTIONAL: Usd = Usd.parse("1.00")
