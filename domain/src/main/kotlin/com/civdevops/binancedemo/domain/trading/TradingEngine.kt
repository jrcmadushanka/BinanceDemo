package com.civdevops.binancedemo.domain.trading

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Scales
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.ceilTo
import com.civdevops.binancedemo.domain.money.divideFloor
import com.civdevops.binancedemo.domain.money.floorTo

/**
 * Pure market-order execution (spec §8.1). No I/O, no clock reads: the caller passes the captured
 * quote and the current monotonic time.
 *
 * Rounding favours the house (spec §3 #3):
 * - buy: `qty = floor(spend / price, 8)`, `cost = ceil(qty × price, 2)`
 * - sell: `proceeds = floor(qty × price, 2)`
 *
 * Because a spend is a 2-dp amount and `qty × price ≤ spend`, `cost ≤ spend` always holds, so a buy
 * can never overdraw. [Wallet]'s non-negative invariant backs this up.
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

    /** Largest accepted spend: the whole USD balance (see the class comment). */
    fun maxBuySpend(wallet: Wallet): Usd = wallet.usd

    /** "Sell all" is the exact BTC balance (spec §8.1). */
    fun maxSellQty(wallet: Wallet): Btc = wallet.btc

    private sealed interface Gate {
        data class Open(val quote: Quote) : Gate

        data class Closed(val error: OrderError) : Gate
    }

    /**
     * Spec §3 #7 gates that do not depend on the amount, in order; the first one that fails wins.
     * Null means trading is open. The trade sheet shows the same reason the use case would return.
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
        // No error means the quote is present (a null quote is NoQuote).
        return if (error != null) Gate.Closed(error) else Gate.Open(checkNotNull(quote))
    }

    /** Fresh means `0 ≤ age ≤ timeout`. A negative age (quote "from the future") is treated as stale. */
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
 * Rebuilds balances from the ledger (spec §9.4: the replay must equal the wallet). Returns null if
 * any step would make a balance negative, which means the ledger is inconsistent.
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
