package com.civdevops.binancedemo.domain.trading

import kotlinx.coroutines.flow.Flow

/** Wallet storage for the active profile. Every query is scoped by `profileId` (spec §6.2, P13). */
interface PortfolioRepository {
    fun observeWallet(profileId: String): Flow<Wallet?>
}

/**
 * Places a market order (spec §8.3). [quote] is the price captured once when the user confirmed;
 * implementations must never re-read it. [clientOrderId] makes a repeated call idempotent.
 */
data class PlaceOrderCommand(
    val profileId: String,
    val clientOrderId: String,
    val request: OrderRequest,
    val quote: Quote?,
)

/**
 * The only way a wallet changes (spec §3 #5): it checks the trade gates, runs [TradingEngine] and
 * writes the wallet, the trade and the seal in one transaction. It makes no network call (§3 #8).
 */
fun interface PlaceMarketOrder {
    suspend operator fun invoke(command: PlaceOrderCommand): OrderResult
}
