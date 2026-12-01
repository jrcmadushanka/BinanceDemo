package com.civdevops.binancedemo.domain.trading

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import kotlinx.coroutines.flow.Flow

/**
 * One ledger row (spec §8.2 `trade`). [id] is the `clientOrderId`; [sequence] is assigned by the
 * database and orders the ledger (spec §7.6). [walletVersion] is the wallet version this trade
 * produced, so a repeated order can return its original fill.
 */
data class Trade(
    val sequence: Long,
    val id: String,
    val profileId: String,
    override val side: Side,
    val price: Price,
    override val qty: Btc,
    override val notional: Usd,
    val usdBefore: Usd,
    val usdAfter: Usd,
    val btcBefore: Btc,
    val btcAfter: Btc,
    val walletVersion: Long,
    val aggTradeId: Long,
    val quoteTime: Long,
    val executedAt: Long,
    val clockSynced: Boolean,
    /** The previous trade's MAC (spec §9.4); null for the first trade. */
    val prevMac: String? = null,
    /** `HMAC(canonical(trade) ‖ prevMac)`, set by the order path. */
    val mac: String? = null,
) : LedgerEntry {

    /** The fill this trade recorded. [receivedElapsed] is not stored (it is only valid for one boot). */
    fun toFill(receivedElapsed: Long): Fill = Fill(
        side = side,
        price = price,
        qty = qty,
        notional = notional,
        walletAfter = Wallet(profileId, usdAfter, btcAfter, walletVersion),
        quote = Quote(price, aggTradeId, quoteTime, receivedElapsed),
    )

    companion object {
        /** The ledger row for [fill], before the database assigns its sequence. */
        fun of(clientOrderId: String, before: Wallet, fill: Fill, executedAt: Long, clockSynced: Boolean) = Trade(
            sequence = 0L,
            id = clientOrderId,
            profileId = before.profileId,
            side = fill.side,
            price = fill.price,
            qty = fill.qty,
            notional = fill.notional,
            usdBefore = before.usd,
            usdAfter = fill.walletAfter.usd,
            btcBefore = before.btc,
            btcAfter = fill.walletAfter.btc,
            walletVersion = fill.walletAfter.version,
            aggTradeId = fill.quote.aggTradeId,
            quoteTime = fill.quote.tradeTime,
            executedAt = executedAt,
            clockSynced = clockSynced,
        )
    }
}

/**
 * Storage for the order path. [transaction] runs its block atomically: if the block throws, nothing it
 * wrote is kept (spec §3 #5). Implementations must not make network calls (spec §3 #8).
 */
interface TradeStore {
    suspend fun <R> transaction(block: suspend TradeTransaction.() -> R): R
}

/** What the order path needs to check and extend the seal (spec §9.4). */
data class SealState(val seal: String?, val lastTradeMac: String?)

interface TradeTransaction {
    suspend fun findTrade(clientOrderId: String): Trade?

    suspend fun wallet(profileId: String): Wallet?

    /** The wallet's stored seal and the newest trade's MAC (spec §9.4). */
    suspend fun sealState(profileId: String): SealState

    /**
     * Writes [wallet] and its [seal] only if the stored version is still [expectedVersion]; returns
     * false otherwise.
     */
    suspend fun updateWallet(wallet: Wallet, expectedVersion: Long, seal: String?): Boolean

    /** Inserts [trade] and returns its assigned sequence. Throws if the id already exists. */
    suspend fun insertTrade(trade: Trade): Long
}

/** Read side of the portfolio, scoped by profile (spec §6.2, P13). */
interface PortfolioRepository {
    fun observeWallet(profileId: String): Flow<Wallet?>

    /** The profile's ledger, newest first. */
    fun observeTrades(profileId: String): Flow<List<Trade>>

    /**
     * Resets the portfolio in one transaction (spec §9.4 "Reset portfolio"): deletes the profile's
     * trades and valuation snapshot and sets the wallet back to the profile's `initialUsd` and 0 BTC.
     * The version keeps increasing so an old wallet row can never be replayed. Returns false if the
     * profile does not exist.
     */
    suspend fun resetPortfolio(profileId: String): Boolean
}

/** Where the use case gets the non-wallet trade gates (spec §3 #7): config flag, halt, integrity. */
fun interface TradingRulesProvider {
    suspend fun current(): TradingRules
}

/** Fixed rules, until config, market halt and integrity state provide live ones. */
class StaticTradingRules(private val rules: TradingRules = TradingRules()) : TradingRulesProvider {
    override suspend fun current(): TradingRules = rules
}

/**
 * Adds the live market halt (spec §7.2) to [base]. Config (Phase 5) and integrity (Phase 6) still
 * come from [base].
 */
class MarketHaltTradingRules(
    private val halted: () -> Boolean,
    private val base: TradingRulesProvider = StaticTradingRules(),
) : TradingRulesProvider {
    override suspend fun current(): TradingRules {
        val rules = base.current()
        return if (halted()) rules.copy(marketHalted = true) else rules
    }
}
