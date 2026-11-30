package com.civdevops.binancedemo.domain.portfolio

import com.civdevops.binancedemo.domain.money.Decimal
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Scales
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.money.divideRounded
import com.civdevops.binancedemo.domain.money.floorTo
import com.civdevops.binancedemo.domain.money.isPositive
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet

/**
 * What the Portfolio and Home cards show (spec §6.4, §6.7). [total] counts BTC only when [priced];
 * [pnl] is against the profile's stored initial credit; [usdShare] is USD's fraction of the total.
 */
data class PortfolioSummary(
    val total: Usd,
    val pnl: Usd,
    val pnlPercent: Decimal,
    val btcValue: Usd,
    val usdShare: Decimal,
    val averageEntry: Price?,
    val priced: Boolean,
)

object PortfolioMath {

    fun summary(wallet: Wallet, price: Price?, initialUsd: Usd, trades: List<Trade>): PortfolioSummary {
        val btcValue = price?.let { Usd.of(wallet.btc.value.multiply(it.value).floorTo(Scales.USD)) } ?: Usd.ZERO
        val total = wallet.usd + btcValue
        val pnl = total - initialUsd
        return PortfolioSummary(
            total = total,
            pnl = pnl,
            pnlPercent = ratio(pnl.value.multiply(HUNDRED), initialUsd.value, PERCENT_SCALE),
            btcValue = btcValue,
            usdShare = ratio(wallet.usd.value, total.value, SHARE_SCALE),
            averageEntry = averageEntry(trades),
            priced = price != null,
        )
    }

    /**
     * Average-cost entry price of the BTC held, from the ledger ([trades] newest first, as stored).
     * A buy adds its cost; a sell removes cost in proportion to the quantity sold, so selling never
     * changes the average. Null when no BTC is held.
     */
    fun averageEntry(trades: List<Trade>): Price? {
        var qty = ZERO
        var cost = ZERO
        for (trade in trades.asReversed()) {
            when (trade.side) {
                Side.BUY -> {
                    qty += trade.qty.value
                    cost += trade.notional.value
                }

                Side.SELL -> {
                    val remaining = qty - trade.qty.value
                    cost = if (remaining.isPositive) cost.multiply(remaining).divideRounded(qty, COST_SCALE) else ZERO
                    qty = if (remaining.isPositive) remaining else ZERO
                }
            }
        }
        return if (qty.isPositive) Price.of(cost.divideRounded(qty, Scales.PRICE)) else null
    }

    private fun ratio(numerator: Decimal, denominator: Decimal, scale: Int): Decimal =
        if (denominator.isPositive) numerator.divideRounded(denominator, scale) else ZERO.divideRounded(ONE, scale)

    private val ZERO = decimal("0")
    private val ONE = decimal("1")
    private val HUNDRED = decimal("100")
    private const val PERCENT_SCALE = 2
    private const val SHARE_SCALE = 4
    private const val COST_SCALE = 10
}
