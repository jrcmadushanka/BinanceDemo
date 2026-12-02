package com.civdevops.binancedemo.domain.trading

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Scales
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.money.divideFloor
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Property tests, 10,000 runs each with a fixed seed so failures can be reproduced. Order sizes are
 * a fraction of the current balance (0 to 130%) so we get a mix of fills, not enough balance and
 * below minimum rejections.
 */
@OptIn(ExperimentalKotest::class)
class TradingEnginePropertyTest {

    private data class Step(val isBuy: Boolean, val basisPoints: Int, val priceCents: Long)

    private val stepArb = Arb.bind(
        Arb.boolean(),
        Arb.int(0..13_000),
        Arb.long(100_000L..20_000_000_00L), // $1,000.00 .. $20,000,000.00
    ) { isBuy, bp, cents -> Step(isBuy, bp, cents) }

    private val config = PropTestConfig(seed = 20_261_130L, iterations = 10_000)
    private val now = 1_000_000L
    private val rules = TradingRules()

    private fun price(cents: Long) = Price.of(decimal(cents.toString()).movePointLeft(Scales.PRICE))

    private fun quote(cents: Long) = Quote(price(cents), aggTradeId = 1, tradeTime = 0, receivedElapsed = now)

    private fun fraction(amount: com.civdevops.binancedemo.domain.money.Decimal, bp: Int, scale: Int) =
        amount.multiply(decimal(bp.toString())).divideFloor(decimal("10000"), scale)

    @Test
    fun randomOrderSequences_keepBalancesNonNegative_andTheLedgerReplayEqualsTheWallet() = runBlocking<Unit> {
        checkAll(config, Arb.list(stepArb, 1..40)) { steps ->
            val initial = Usd.parse("10000.00")
            var wallet = Wallet("demo-p", initial, Btc.ZERO, version = 0)
            val fills = mutableListOf<Fill>()

            for (step in steps) {
                val request = if (step.isBuy) {
                    OrderRequest.Buy(Usd.of(fraction(wallet.usd.value, step.basisPoints, Scales.USD)))
                } else {
                    OrderRequest.Sell(Btc.of(fraction(wallet.btc.value, step.basisPoints, Scales.BTC)))
                }
                when (val result = TradingEngine.execute(wallet, quote(step.priceCents), request, now, rules)) {
                    is OrderResult.Filled -> {
                        val after = result.fill.walletAfter
                        assertFalse("USD went negative: $after", after.usd.isNegative)
                        assertFalse("BTC went negative: $after", after.btc.isNegative)
                        assertEquals(wallet.version + 1, after.version)
                        assertTrue(result.fill.qty.isPositive)
                        assertTrue(result.fill.notional >= MIN_NOTIONAL)
                        assertRoundingFavoursTheHouse(result.fill)
                        wallet = after
                        fills += result.fill
                    }

                    // Rejected orders don't change anything, the wallet just carries over.
                    is OrderResult.Rejected -> Unit
                }
            }

            val replayed = LedgerReplay.replay(initial, fills)
            assertEquals(LedgerReplay.Balances(wallet.usd, wallet.btc), replayed)
        }
    }

    /**
     * A buy pays at least the exact `qty × price` and a sell gets at most that, and the difference
     * is always less than one cent.
     */
    private fun assertRoundingFavoursTheHouse(fill: Fill) {
        val exact = fill.qty.value.multiply(fill.price.value)
        val diff = fill.notional.value.subtract(exact)
        val cent = decimal("0.01")
        when (fill.side) {
            Side.BUY -> assertTrue("buy paid less than exact: $fill", diff.signum() >= 0 && diff < cent)
            Side.SELL -> assertTrue("sell received more than exact: $fill", diff.signum() <= 0 && diff.negate() < cent)
        }
    }

    @Test
    fun buyThenSellAllAtTheSamePrice_neverEndsWithMoreUsd() = runBlocking<Unit> {
        checkAll(config, Arb.int(100..1_000_000), Arb.long(100_000L..20_000_000_00L)) { spendCents, priceCents ->
            val start = Wallet("demo-p", Usd.parse("10000.00"), Btc.ZERO, version = 0)
            val spend = Usd.of(decimal(spendCents.toString()).movePointLeft(Scales.USD))
            val q = quote(priceCents)

            val bought = TradingEngine.execute(start, q, OrderRequest.Buy(spend), now, rules)
            if (bought is OrderResult.Filled) {
                val afterBuy = bought.fill.walletAfter
                val sold = TradingEngine.execute(afterBuy, q, OrderRequest.Sell(afterBuy.btc), now, rules)
                val usdEnd = when (sold) {
                    is OrderResult.Filled -> sold.fill.walletAfter.usd

                    // Dust worth less than $1 can't be sold, so the USD already spent doesn't come
                    // back.
                    is OrderResult.Rejected -> afterBuy.usd
                }
                assertTrue("usd_end $usdEnd > usd_start ${start.usd}", usdEnd <= start.usd)
            }
        }
    }

    @Test
    fun rejectedOrders_neverReturnAWallet_andRepeatDeterministically() = runBlocking<Unit> {
        checkAll(config, stepArb) { step ->
            val wallet = Wallet("demo-p", Usd.parse("50.00"), Btc.parse("0.0001"), version = 3)
            val request = if (step.isBuy) {
                OrderRequest.Buy(Usd.of(fraction(decimal("200.00"), step.basisPoints, Scales.USD)))
            } else {
                OrderRequest.Sell(Btc.of(fraction(decimal("0.001"), step.basisPoints, Scales.BTC)))
            }
            val first = TradingEngine.execute(wallet, quote(step.priceCents), request, now, rules)
            val second = TradingEngine.execute(wallet, quote(step.priceCents), request, now, rules)
            assertEquals(first, second)
            assertEquals(Wallet("demo-p", Usd.parse("50.00"), Btc.parse("0.0001"), version = 3), wallet)
        }
    }
}
