package com.civdevops.binancedemo.domain.integrity

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.testing.FakeClock
import com.civdevops.binancedemo.domain.testing.FakeMacProvider
import com.civdevops.binancedemo.domain.testing.InMemoryTradeStore
import com.civdevops.binancedemo.domain.testing.InMemoryValuationRepository
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.trading.OrderError
import com.civdevops.binancedemo.domain.trading.OrderRequest
import com.civdevops.binancedemo.domain.trading.OrderResult
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrderUseCase
import com.civdevops.binancedemo.domain.trading.PlaceOrderCommand
import com.civdevops.binancedemo.domain.trading.Quote
import com.civdevops.binancedemo.domain.trading.TradingRules
import com.civdevops.binancedemo.domain.trading.Wallet
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tamper tests that run through the real order path, using an in-memory store. */
class IntegrityTest {

    private val clock = FakeClock()
    private val macs = FakeMacProvider()
    private val sealer = IntegritySealer(macs)
    private val store = InMemoryTradeStore(sealer)
    private val initialUsd = Usd.parse("10000.00")
    private val monitor = IntegrityMonitor({ store.ledger(it, initialUsd) }, sealer)
    private val placeOrder = PlaceMarketOrderUseCase(
        store = store,
        valuations = InMemoryValuationRepository(),
        rules = { TradingRules() },
        serverClock = ServerClock(clock, clock),
        elapsedClock = clock,
        sealer = sealer,
        integrity = monitor,
    )

    private fun seed() = store.putWallet(Wallet(P, initialUsd, Btc.ZERO, 0))

    private fun quote() = Quote(Price.parse("60000.00"), 1L, 1_764_500_000_000L, clock.elapsedMillis())

    private suspend fun buy(spend: String, id: String) =
        placeOrder(PlaceOrderCommand(P, id, OrderRequest.Buy(Usd.parse(spend)), quote()))

    private suspend fun sell(qty: String, id: String) =
        placeOrder(PlaceOrderCommand(P, id, OrderRequest.Sell(Btc.parse(qty)), quote()))

    /** Seeds the wallet and makes three trades: buy, buy, sell. */
    private suspend fun ledgerOfThree() {
        seed()
        assertTrue(buy("1000.00", "o-1") is OrderResult.Filled)
        assertTrue(buy("500.00", "o-2") is OrderResult.Filled)
        assertTrue(sell("0.01000000", "o-3") is OrderResult.Filled)
    }

    private fun check() = store.ledger(P, initialUsd)!!.let {
        sealer.checkLedger(it.initialUsd, it.wallet, it.seal, it.trades)
    }

    private fun OrderResult.rejection(): OrderError? = (this as? OrderResult.Rejected)?.error

    @Test
    fun orders_chainTheTradeMacs_andSealTheWallet() = runTest {
        ledgerOfThree()

        val trades = store.trades.sortedBy { it.sequence }
        assertNull(trades[0].prevMac)
        assertEquals(trades[0].mac, trades[1].prevMac)
        assertEquals(trades[1].mac, trades[2].prevMac)
        assertTrue(trades.all { it.mac != null })
        assertNull(check())
        assertEquals(IntegrityStatus.Ok, monitor.verify(P))
    }

    @Test
    fun aSeededWallet_withNoTrades_verifies() = runTest {
        seed()

        assertEquals(IntegrityStatus.Ok, monitor.verify(P))
    }

    @Test
    fun aModifiedAmount_breaksTheChain() = runTest {
        ledgerOfThree()
        store.tamperTrades { trades ->
            trades.map {
                if (it.id ==
                    "o-2"
                ) {
                    it.copy(notional = Usd.parse("1.00"))
                } else {
                    it
                }
            }
        }

        assertEquals(IntegrityFailure.TRADE_CHAIN, check())
    }

    @Test
    fun aDeletedTrade_breaksTheChain() = runTest {
        ledgerOfThree()
        store.tamperTrades { trades -> trades.filterNot { it.id == "o-2" } }

        assertEquals(IntegrityFailure.TRADE_CHAIN, check())
    }

    @Test
    fun reorderedTrades_breakTheChain() = runTest {
        ledgerOfThree()
        store.tamperTrades { trades ->
            val (a, b) = trades[0] to trades[1]
            listOf(b.copy(sequence = a.sequence), a.copy(sequence = b.sequence), trades[2])
        }

        assertEquals(IntegrityFailure.TRADE_CHAIN, check())
    }

    @Test
    fun anEditedWalletBalance_failsTheReplay_andTheOrderPath() = runTest {
        ledgerOfThree()
        val wallet = store.wallets.getValue(P)
        store.tamperWallet(wallet.copy(usd = Usd.parse("999999.00")))

        assertEquals(IntegrityFailure.REPLAY_MISMATCH, check())
        assertEquals(OrderError.IntegrityLocked, buy("10.00", "o-4").rejection())
        assertEquals(IntegrityStatus.Locked(IntegrityFailure.WALLET_SEAL), monitor.status(P).first())
        assertEquals(3, store.trades.size)
    }

    @Test
    fun aReplayedOldWalletRow_failsTheSeal() = runTest {
        seed()
        buy("1000.00", "o-1")
        val oldWallet = store.wallets.getValue(P)
        val oldSeal = store.seal(P)
        buy("1000.00", "o-2")
        // Put back an old wallet row (with its seal that was valid back then) but keep the newer
        // trades.
        store.tamperWallet(oldWallet)

        assertNotNull(oldSeal)
        assertFalse(sealer.checkWallet(oldWallet, oldSeal, store.trades.maxBy { it.sequence }.mac) == null)
        assertEquals(OrderError.IntegrityLocked, buy("10.00", "o-3").rejection())
    }

    @Test
    fun aLostKey_isAnIntegrityFailure_notAFreshAccount() = runTest {
        ledgerOfThree()
        macs.loseKey(P)

        assertEquals(IntegrityStatus.Locked(IntegrityFailure.KEY_MISSING), monitor.verify(P))
        assertEquals(OrderError.IntegrityLocked, buy("10.00", "o-4").rejection())
    }

    @Test
    fun aLockedProfile_cannotTrade_untilReset() = runTest {
        ledgerOfThree()
        macs.loseKey(P)
        monitor.verify(P)
        assertTrue(monitor.isLocked(P))

        assertTrue(store.reset(P, initialUsd))
        assertEquals(IntegrityStatus.Ok, monitor.verify(P))
        assertTrue(buy("10.00", "o-5") is OrderResult.Filled)
    }

    @Test
    fun aLockFromTheOrderPath_isKeptUntilAVerifyPasses() = runTest {
        seed()
        monitor.lock(P, IntegrityFailure.WALLET_SEAL)

        assertEquals(OrderError.IntegrityLocked, buy("10.00", "o-1").rejection())
        assertEquals(0, store.trades.size)
    }

    @Test
    fun aMissingSeal_failsTheWalletCheck() {
        val wallet = Wallet(P, initialUsd, Btc.ZERO, 0)

        assertEquals(IntegrityFailure.WALLET_SEAL, sealer.checkWallet(wallet, null, null))
        assertNull(sealer.checkWallet(wallet, sealer.walletSeal(wallet, null), null))
    }

    @Test
    fun aConsistentlyResealedButImpossibleTrade_failsTheReplay() = runTest {
        // You'd need the key to do this. Shows that replay also checks the before/after balances.
        ledgerOfThree()
        store.tamperTrades { trades ->
            var prev: String? = null
            trades.sortedBy { it.sequence }.map { t ->
                val edited = if (t.id == "o-1") t.copy(usdAfter = Usd.parse("9999.00")) else t
                val mac = sealer.tradeMac(edited, prev)
                edited.copy(prevMac = prev, mac = mac).also { prev = mac }
            }
        }

        assertEquals(IntegrityFailure.REPLAY_MISMATCH, check())
    }

    @Test
    fun aMissingOrTruncatedMac_breaksTheChain() = runTest {
        ledgerOfThree()
        store.tamperTrades { trades -> trades.map { if (it.id == "o-3") it.copy(mac = null) else it } }
        assertEquals(IntegrityFailure.TRADE_CHAIN, check())

        store.tamperTrades { trades -> trades.map { if (it.id == "o-3") it.copy(mac = "abc") else it } }
        assertEquals(IntegrityFailure.TRADE_CHAIN, check())
    }

    @Test
    fun aWrongSeal_failsTheWalletCheck() {
        val wallet = Wallet(P, initialUsd, Btc.ZERO, 0)
        val seal = sealer.walletSeal(wallet, null)!!

        assertEquals(IntegrityFailure.WALLET_SEAL, sealer.checkWallet(wallet, seal.dropLast(1), null))
        assertEquals(IntegrityFailure.WALLET_SEAL, sealer.checkWallet(wallet, seal.reversed(), null))
        assertEquals(IntegrityFailure.WALLET_SEAL, sealer.checkWallet(wallet.copy(version = 1), seal, null))
    }

    @Test
    fun aResealedSellOfMoreThanWasHeld_failsTheReplay() = runTest {
        ledgerOfThree()
        store.tamperTrades { trades ->
            var prev: String? = null
            trades.sortedBy { it.sequence }.map { t ->
                val edited = if (t.id == "o-3") {
                    val qty = Btc.parse("5.00000000")
                    t.copy(qty = qty, btcAfter = t.btcBefore - qty)
                } else {
                    t
                }
                val mac = sealer.tradeMac(edited, prev)
                edited.copy(prevMac = prev, mac = mac).also { prev = mac }
            }
        }

        assertEquals(IntegrityFailure.REPLAY_MISMATCH, check())
    }

    @Test
    fun anUnreadableLedger_locks() = runTest {
        val broken = IntegrityMonitor({ throw ArithmeticException("bad scale") }, sealer)

        assertEquals(IntegrityStatus.Locked(IntegrityFailure.UNREADABLE), broken.verify(P))
    }

    @Test
    fun anUnknownProfile_staysUnchecked() = runTest {
        assertEquals(IntegrityStatus.Unchecked, monitor.verify("nobody"))
        assertEquals(IntegrityStatus.Unchecked, monitor.status("nobody").first())
    }

    private companion object {
        const val P = "p1"
    }
}
