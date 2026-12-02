package com.civdevops.binancedemo.domain.trading

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Scales
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.ceilTo
import com.civdevops.binancedemo.domain.money.divideFloor
import com.civdevops.binancedemo.domain.money.floorTo

/**
 * Executes market orders. No I/O and no clock reads, the caller passes in the quote and the current
 * monotonic time.
 *
 * Rounding always favours the house:
 * - buy: `qty = floor(spend / price, 8)`, `cost = ceil(qty × price, 2)`
 * - sell: `proceeds = floor(qty × price, 2)`
 *
 * Since spend has 2 decimals and `qty × price ≤ spend`, `cost ≤ spend` is always true so a buy
 * can't overdraw. [Wallet] also refuses negative balances just in case.
 */
object TradingEngine {

    fun execute(
        wallet: Wallet,
        quote: Quote?,
        request: OrderRequest,
        nowElapsed: Long,
        rules: TradingRules,
    ): OrderResult = when (val gate = gate(quote, nowElapsed, rules)) {
        is Gate.Closed -> OrderResult.Rejected(gate.error)

        is Gate.Open -> when (request) {
            is OrderRequest.Buy -> buy(wallet, gate.quote, request.spend)
            is OrderRequest.Sell -> sell(wallet, gate.quote, request.qty)
        }
    }

    /** Max you can spend is the whole USD balance. */
    fun maxBuySpend(wallet: Wallet): Usd = wallet.usd

    /** "Sell all" sells the exact BTC balance. */
    fun maxSellQty(wallet: Wallet): Btc = wallet.btc

    private sealed interface Gate {
        data class Open(val quote: Quote) : Gate

        data class Closed(val error: OrderError) : Gate
    }

    /**
     * Checks that don't depend on the amount, in order. The first one that fails is returned, null
     * means trading is open. The trade sheet shows the same reason the use case would give.
     */
    fun gateError(quote: Quote?, nowElapsed: Long, rules: TradingRules): OrderError? = when {
        !rules.tradingEnabled -> OrderError.TradingDisabled
        rules.marketHalted -> OrderError.MarketHalted
        !rules.integrityOk -> OrderError.IntegrityLocked
        quote == null -> OrderError.NoQuote
        !quote.price.isPositive -> OrderError.InvalidAmount
        isStale(quote, nowElapsed, rules.staleTimeoutMs) -> OrderError.StaleQuote
        else -> null
    }

    private fun gate(quote: Quote?, nowElapsed: Long, rules: TradingRules): Gate {
        val error = gateError(quote, nowElapsed, rules)
        // No error means we have a quote (a null quote gives NoQuote).
        return if (error != null) Gate.Closed(error) else Gate.Open(checkNotNull(quote))
    }

    /** Fresh means `0 ≤ age ≤ timeout`. A negative age (quote from the future) counts as stale. */
    private fun isStale(quote: Quote, nowElapsed: Long, timeoutMs: Long): Boolean {
        val age = nowElapsed - quote.receivedElapsed
        return age < 0 || age > timeoutMs
    }

    private fun buy(wallet: Wallet, quote: Quote, spend: Usd): OrderResult {
        val price = quote.price.value
        val qty = Btc.of(spend.value.divideFloor(price, Scales.BTC))
        val cost = Usd.of(qty.value.multiply(price).ceilTo(Scales.USD))
        val error = when {
            !spend.isPositive -> OrderError.InvalidAmount
            spend < MIN_NOTIONAL -> OrderError.BelowMinimum
            spend > wallet.usd -> OrderError.InsufficientUsd
            !qty.isPositive || cost < MIN_NOTIONAL -> OrderError.BelowMinimum
            else -> null
        }
        if (error != null) return OrderResult.Rejected(error)
        val after = wallet.copy(usd = wallet.usd - cost, btc = wallet.btc + qty, version = wallet.version + 1)
        return OrderResult.Filled(Fill(Side.BUY, quote.price, qty, cost, after, quote))
    }

    private fun sell(wallet: Wallet, quote: Quote, qty: Btc): OrderResult {
        val proceeds = Usd.of(qty.value.multiply(quote.price.value).floorTo(Scales.USD))
        val error = when {
            !qty.isPositive -> OrderError.InvalidAmount
            qty > wallet.btc -> OrderError.InsufficientBtc
            proceeds < MIN_NOTIONAL -> OrderError.BelowMinimum
            else -> null
        }
        if (error != null) return OrderResult.Rejected(error)
        val after = wallet.copy(usd = wallet.usd + proceeds, btc = wallet.btc - qty, version = wallet.version + 1)
        return OrderResult.Filled(Fill(Side.SELL, quote.price, qty, proceeds, after, quote))
    }
}

/**
 * Rebuilds the balances from the ledger, which has to match the wallet. Returns null if a balance
 * would go negative at any point, because then the ledger is broken.
 */
object LedgerReplay {
    data class Balances(val usd: Usd, val btc: Btc)

    fun replay(initialUsd: Usd, entries: List<LedgerEntry>): Balances? {
        var usd = initialUsd
        var btc = Btc.ZERO
        for (entry in entries) {
            when (entry.side) {
                Side.BUY -> {
                    usd -= entry.notional
                    btc += entry.qty
                }

                Side.SELL -> {
                    usd += entry.notional
                    btc -= entry.qty
                }
            }
            if (usd.isNegative || btc.isNegative) return null
        }
        return Balances(usd, btc)
    }
}
