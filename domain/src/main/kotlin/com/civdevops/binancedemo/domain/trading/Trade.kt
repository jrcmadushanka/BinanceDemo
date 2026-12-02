package com.civdevops.binancedemo.domain.trading

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import kotlinx.coroutines.flow.Flow

/**
 * One row in the ledger. [id] is the `clientOrderId` and [sequence] comes from the database and
 * decides the order of the ledger. [walletVersion] is the wallet version this trade created, so a
 * repeated order can return the original fill.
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
    /** MAC of the trade before this one, null for the first trade. */
    val prevMac: String? = null,
    /** `HMAC(canonical(trade) ‖ prevMac)`, filled in by the order path. */
    val mac: String? = null,
) : LedgerEntry {

    /**
     * The fill for this trade. [receivedElapsed] isn't stored because it only makes sense for one
     * boot.
     */
    fun toFill(receivedElapsed: Long): Fill = Fill(
        side = side,
        price = price,
        qty = qty,
        notional = notional,
        walletAfter = Wallet(profileId, usdAfter, btcAfter, walletVersion),
        quote = Quote(price, aggTradeId, quoteTime, receivedElapsed),
    )

    companion object {
        /** Ledger row for [fill], before the database gives it a sequence. */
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
 * Storage used by the order path. [transaction] is atomic, if the block throws nothing it wrote is
 * kept. No network calls allowed in here.
 */
interface TradeStore {
    suspend fun <R> transaction(block: suspend TradeTransaction.() -> R): R
}

/** What the order path needs to check and extend the seal. */
data class SealState(val seal: String?, val lastTradeMac: String?)

interface TradeTransaction {
    suspend fun findTrade(clientOrderId: String): Trade?

    suspend fun wallet(profileId: String): Wallet?

    /** Stored wallet seal and the latest trade MAC. */
    suspend fun sealState(profileId: String): SealState

    /**
     * Saves [wallet] and its [seal] only if the stored version is still [expectedVersion]. Returns
     * false if someone else changed it first.
     */
    suspend fun updateWallet(wallet: Wallet, expectedVersion: Long, seal: String?): Boolean

    /** Inserts [trade] and returns its sequence. Throws if the id is already used. */
    suspend fun insertTrade(trade: Trade): Long
}

/** Read side of the portfolio, always per profile. */
interface PortfolioRepository {
    fun observeWallet(profileId: String): Flow<Wallet?>

    /** Trades for the profile, newest first. */
    fun observeTrades(profileId: String): Flow<List<Trade>>

    /**
     * Resets the portfolio in one transaction: deletes the trades and valuation snapshot and puts
     * the wallet back to `initialUsd` and 0 BTC. The version keeps going up so an old wallet row
     * can't be replayed. Returns false if the profile doesn't exist.
     */
    suspend fun resetPortfolio(profileId: String): Boolean
}

/**
 * Gives the use case the trade checks that aren't about the wallet: config flag, halt and
 * integrity.
 */
fun interface TradingRulesProvider {
    suspend fun current(): TradingRules
}

/** Rules that never change. Handy for tests. */
class StaticTradingRules(private val rules: TradingRules = TradingRules()) : TradingRulesProvider {
    override suspend fun current(): TradingRules = rules
}

/** Adds the live market halt flag on top of [base]. Everything else still comes from [base]. */
class MarketHaltTradingRules(
    private val halted: () -> Boolean,
    private val base: TradingRulesProvider = StaticTradingRules(),
) : TradingRulesProvider {
    override suspend fun current(): TradingRules {
        val rules = base.current()
        return if (halted()) rules.copy(marketHalted = true) else rules
    }
}
