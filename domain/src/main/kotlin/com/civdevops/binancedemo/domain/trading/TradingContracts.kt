package com.civdevops.binancedemo.domain.trading

/**
 * Input for a market order. [quote] is the price taken once when the user tapped confirm and must
 * not be read again. [clientOrderId] makes repeated calls safe.
 */
data class PlaceOrderCommand(
    val profileId: String,
    val clientOrderId: String,
    val request: OrderRequest,
    val quote: Quote?,
)

/**
 * The only way a wallet can change. Checks the trade rules, runs [TradingEngine] and writes the
 * wallet, trade and seal in one transaction. Never calls the network.
 */
fun interface PlaceMarketOrder {
    suspend operator fun invoke(command: PlaceOrderCommand): OrderResult
}
