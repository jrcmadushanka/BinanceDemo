package com.civdevops.binancedemo.domain.trading

import com.civdevops.binancedemo.domain.market.PRICE_CHANGE_WARN_PERCENT
import com.civdevops.binancedemo.domain.money.AmountParse
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal

/**
 * The trade sheet's live estimate (spec §6.6). It runs the same [TradingEngine] the order will run,
 * so the estimate and the reasons shown match what Confirm would do. The use case still decides.
 */
sealed interface TradePreview {
    data object Empty : TradePreview

    /** A rule that does not depend on the amount: trading is not possible right now. */
    data class Blocked(val reason: OrderError) : TradePreview

    /** The amount itself is wrong (zero, below minimum, more than the balance, malformed). */
    data class Invalid(val reason: OrderError) : TradePreview

    data class Estimate(val fill: Fill) : TradePreview

    companion object {
        @Suppress("LongParameterList")
        fun of(
            wallet: Wallet?,
            quote: Quote?,
            side: Side,
            input: AmountParse,
            rules: TradingRules,
            nowElapsed: Long,
        ): TradePreview {
            val blocked = if (wallet ==
                null
            ) {
                OrderError.NoProfile
            } else {
                TradingEngine.gateError(quote, nowElapsed, rules)
            }
            return when {
                blocked != null -> Blocked(blocked)
                input == AmountParse.Empty -> Empty
                input !is AmountParse.Valid -> Invalid(OrderError.InvalidAmount)
                else -> estimate(checkNotNull(wallet), quote, request(side, input), rules, nowElapsed)
            }
        }

        private fun request(side: Side, input: AmountParse.Valid): OrderRequest = when (side) {
            Side.BUY -> OrderRequest.Buy(Usd.of(input.value))
            Side.SELL -> OrderRequest.Sell(Btc.of(input.value))
        }

        private fun estimate(
            wallet: Wallet,
            quote: Quote?,
            request: OrderRequest,
            rules: TradingRules,
            nowElapsed: Long,
        ): TradePreview = when (val result = TradingEngine.execute(wallet, quote, request, nowElapsed, rules)) {
            is OrderResult.Filled -> Estimate(result.fill)
            is OrderResult.Rejected -> Invalid(result.error)
        }

        /** True when the price moved more than [PRICE_CHANGE_WARN_PERCENT] between Review and Confirm. */
        fun priceMoved(reviewed: Price, current: Price): Boolean {
            val change = (current.value - reviewed.value).abs().multiply(HUNDRED)
            return change > reviewed.value.multiply(WARN_PERCENT)
        }

        private val HUNDRED = decimal("100")
        private val WARN_PERCENT = decimal(PRICE_CHANGE_WARN_PERCENT.toString())
    }
}
