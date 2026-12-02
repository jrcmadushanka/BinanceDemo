package com.civdevops.binancedemo.domain.trading

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.portfolio.ValuationSnapshot
import com.civdevops.binancedemo.domain.testing.FakeClock
import com.civdevops.binancedemo.domain.testing.InMemoryTradeStore
import com.civdevops.binancedemo.domain.testing.InMemoryValuationRepository
import com.civdevops.binancedemo.domain.testing.testMonitor
import com.civdevops.binancedemo.domain.time.ServerClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs against an in-memory store that behaves like SQLite (one writer, rollback on throw). */
class PlaceMarketOrderUseCaseTest {

    private val clock = FakeClock()
    private val serverClock = ServerClock(wall = clock, elapsed = clock)
    private val store = InMemoryTradeStore()
    private val valuations = InMemoryValuationRepository()
    private var rules = TradingRules()

    private fun useCase(store: TradeStore = this.store) = PlaceMarketOrderUseCase(
        store = store,
        valuations = valuations,
        rules = { rules },
        serverClock = serverClock,
        elapsedClock = clock,
        sealer = this.store.sealer,
        integrity = integrity,
    )

    private val integrity = testMonitor(store.sealer)

    private val placeOrder = useCase()

    private fun seed(usd: String = "10000.00", btc: String = "0", version: Long = 0) =
        store.putWallet(Wallet(PROFILE, Usd.parse(usd), Btc.parse(btc), version))

    private fun quote(price: String = "65210.45") =
        Quote(Price.parse(price), aggTradeId = 42L, tradeTime = QUOTE_TIME, receivedElapsed = clock.elapsedMillis())

    private fun buy(spend: String, id: String = "order-1", profileId: String = PROFILE, quote: Quote? = quote()) =
        PlaceOrderCommand(profileId, id, OrderRequest.Buy(Usd.parse(spend)), quote)

    private fun sell(qty: String, id: String = "order-1", quote: Quote? = quote()) =
        PlaceOrderCommand(PROFILE, id, OrderRequest.Sell(Btc.parse(qty)), quote)

    /** Server time 1,764,500,123,000 with a 100 ms round trip, so 1,764,500,123,050 when received. */
    private fun syncServerClock() = serverClock.onServerTime(
        serverTimeMs = 1_764_500_123_000L,
        sentElapsed = clock.elapsedMillis() - 100,
        receivedElapsed = clock.elapsedMillis(),
    )

    private fun OrderResult.filled(): Fill =
        (this as? OrderResult.Filled)?.fill ?: throw AssertionError("expected a fill, got $this")

    private fun OrderResult.rejection(): OrderError =
        (this as? OrderResult.Rejected)?.error ?: throw AssertionError("expected a rejection, got $this")

    @Test
    fun buy_writesTheWalletAndTheTradeInOneCommit() = runTest {
        seed()
        syncServerClock()

        val fill = placeOrder(buy("1000")).filled()

        val expectedWallet = Wallet(PROFILE, Usd.parse("9000.00"), Btc.parse("0.01533496"), version = 1)
        assertEquals(expectedWallet, fill.walletAfter)
        assertEquals(expectedWallet, store.wallets[PROFILE])
        assertEquals(1, store.commits)
        val expectedTrade = Trade(
            sequence = 1,
            id = "order-1",
            profileId = PROFILE,
            side = Side.BUY,
            price = Price.parse("65210.45"),
            qty = Btc.parse("0.01533496"),
            notional = Usd.parse("1000.00"),
            usdBefore = Usd.parse("10000.00"),
            usdAfter = Usd.parse("9000.00"),
            btcBefore = Btc.ZERO,
            btcAfter = Btc.parse("0.01533496"),
            walletVersion = 1,
            aggTradeId = 42L,
            quoteTime = QUOTE_TIME,
            executedAt = 1_764_500_123_050L,
            clockSynced = true,
        )
        val mac = store.sealer.tradeMac(expectedTrade, prevMac = null)
        assertEquals(listOf(expectedTrade.copy(prevMac = null, mac = mac)), store.trades)
        assertEquals(store.sealer.walletSeal(expectedWallet, mac), store.seal(PROFILE))
    }

    @Test
    fun sell_recordsTheBalancesBeforeAndAfter() = runTest {
        seed(usd = "0.00", btc = "0.5", version = 7)

        val fill = placeOrder(sell("0.2")).filled()

        // proceeds = floor(0.2 × 65210.45, 2) = 13042.09
        assertEquals(Wallet(PROFILE, Usd.parse("13042.09"), Btc.parse("0.3"), version = 8), fill.walletAfter)
        val trade = store.trades.single()
        assertEquals(Side.SELL, trade.side)
        assertEquals(Usd.parse("13042.09"), trade.notional)
        assertEquals(Usd.parse("0.00"), trade.usdBefore)
        assertEquals(Btc.parse("0.5"), trade.btcBefore)
        assertEquals(Btc.parse("0.3"), trade.btcAfter)
        assertEquals(8L, trade.walletVersion)
    }

    @Test
    fun executedAt_fallsBackToWallTime_whenTheServerClockIsNotSynced() = runTest {
        seed()

        placeOrder(buy("1000"))

        val trade = store.trades.single()
        assertEquals(clock.wallMillis, trade.executedAt)
        assertEquals(false, trade.clockSynced)
    }

    @Test
    fun repeatedClientOrderId_returnsTheOriginalFill_andChangesBalancesOnce() = runTest {
        seed()
        val command = buy("1000")

        val first = placeOrder(command).filled()
        val second = placeOrder(command).filled()

        assertEquals(first, second)
        assertEquals(1, store.trades.size)
        assertEquals(
            Wallet(PROFILE, Usd.parse("9000.00"), Btc.parse("0.01533496"), version = 1),
            store.wallets[PROFILE],
        )
    }

    @Test
    fun repeatedClientOrderId_isAnsweredBeforeTheGates_evenOnceTheQuoteIsStale() = runTest {
        seed()
        val command = buy("1000")
        val first = placeOrder(command).filled()

        clock.advance(60_000)
        rules = TradingRules(tradingEnabled = false)

        assertEquals(first, placeOrder(command).filled())
        assertEquals(1, store.trades.size)
    }

    @Test
    fun clientOrderIdOfAnotherProfile_isRejected_andNothingChanges() = runTest {
        seed()
        store.putWallet(Wallet("other", Usd.parse("50.00"), Btc.ZERO, 0))
        placeOrder(buy("1000", id = "shared"))

        val result = placeOrder(buy("10", id = "shared", profileId = "other"))

        assertEquals(OrderError.Persistence, result.rejection())
        assertEquals(Wallet("other", Usd.parse("50.00"), Btc.ZERO, 0), store.wallets["other"])
        assertEquals(1, store.trades.size)
    }

    @Test
    fun missingWallet_isNoProfile() = runTest {
        assertEquals(OrderError.NoProfile, placeOrder(buy("1000")).rejection())
        assertTrue(store.trades.isEmpty())
    }

    @Test
    fun engineRejection_leavesTheWalletUnchanged() = runTest {
        seed(usd = "500.00")

        assertEquals(OrderError.InsufficientUsd, placeOrder(buy("1000")).rejection())

        assertEquals(Wallet(PROFILE, Usd.parse("500.00"), Btc.ZERO, 0), store.wallets[PROFILE])
        assertTrue(store.trades.isEmpty())
        assertTrue(valuations.saved.isEmpty())
    }

    @Test
    fun rulesFromTheProvider_areApplied() = runTest {
        seed()
        rules = TradingRules(tradingEnabled = false)
        assertEquals(OrderError.TradingDisabled, placeOrder(buy("1000")).rejection())

        rules = TradingRules(integrityOk = false)
        assertEquals(OrderError.IntegrityLocked, placeOrder(buy("1000", id = "order-2")).rejection())
        assertTrue(store.trades.isEmpty())
    }

    @Test
    fun staleness_usesTheMonotonicClock_atExecution() = runTest {
        seed()
        val captured = quote()
        clock.advance(rules.staleTimeoutMs + 1)

        assertEquals(OrderError.StaleQuote, placeOrder(buy("1000", quote = captured)).rejection())
    }

    @Test
    fun missingQuote_isNoQuote() = runTest {
        seed()
        assertEquals(OrderError.NoQuote, placeOrder(buy("1000", quote = null)).rejection())
    }

    @Test
    fun failureAfterTheWalletWrite_rollsBackBoth_andIsAPersistenceError() = runTest {
        seed()
        store.failInsertTrade = true

        assertEquals(OrderError.Persistence, placeOrder(buy("1000")).rejection())

        assertEquals(Wallet(PROFILE, Usd.parse("10000.00"), Btc.ZERO, 0), store.wallets[PROFILE])
        assertTrue(store.trades.isEmpty())
        assertEquals(0, store.commits)
    }

    @Test
    fun walletChangedUnderneath_isAPersistenceError_andNothingIsWritten() = runTest {
        seed()
        val staleVersionStore = object : TradeStore {
            override suspend fun <R> transaction(block: suspend TradeTransaction.() -> R): R = store.transaction {
                val inner = this
                object : TradeTransaction by inner {
                    override suspend fun updateWallet(wallet: Wallet, expectedVersion: Long, seal: String?) = false
                }.block()
            }
        }

        assertEquals(OrderError.Persistence, useCase(staleVersionStore)(buy("1000")).rejection())
        assertTrue(store.trades.isEmpty())
        assertEquals(Usd.parse("10000.00"), store.wallets.getValue(PROFILE).usd)
    }

    @Test
    fun twoConcurrentOrders_whereTheBalanceCoversOne_exactlyOneFills() = runBlocking<Unit> {
        seed(usd = "1500.00")

        val results = (1..2).map { n ->
            async(Dispatchers.Default) { placeOrder(buy("1000", id = "order-$n")) }
        }.awaitAll()

        assertEquals(1, results.count { it is OrderResult.Filled })
        assertEquals(
            listOf(OrderError.InsufficientUsd),
            results.filterIsInstance<OrderResult.Rejected>().map {
                it.error
            },
        )
        assertEquals(Usd.parse("500.00"), store.wallets.getValue(PROFILE).usd)
        assertEquals(1, store.trades.size)
    }

    @Test
    fun afterAFill_theValuationSnapshotIsSaved() = runTest {
        seed()
        syncServerClock()

        placeOrder(buy("1000"))

        // 9000.00 + floor(0.01533496 × 65210.45 = 999.99964…, 2) = 9999.99
        val expected = ValuationSnapshot(
            profileId = PROFILE,
            price = Price.parse("65210.45"),
            priceTime = QUOTE_TIME,
            totalUsd = Usd.parse("9999.99"),
            savedAt = 1_764_500_123_050L,
        )
        assertEquals(expected, valuations.saved[PROFILE])
    }

    @Test
    fun aFailedValuationSave_doesNotUndoACommittedOrder() = runTest {
        seed()
        valuations.failSave = true

        placeOrder(buy("1000")).filled()

        assertEquals(1, store.trades.size)
    }

    @Test
    fun cancellation_isNotSwallowedAsAPersistenceError() = runTest {
        seed()
        val cancelling = object : TradeStore {
            override suspend fun <R> transaction(block: suspend TradeTransaction.() -> R): R =
                throw CancellationException("cancelled")
        }
        val thrown = try {
            useCase(cancelling)(buy("1000"))
            null
        } catch (e: CancellationException) {
            e
        }
        assertEquals("cancelled", thrown?.message)
    }

    @Test
    fun staticRules_returnWhatTheyWereGiven() = runTest {
        assertEquals(TradingRules(), StaticTradingRules().current())
        assertEquals(TradingRules(marketHalted = true), StaticTradingRules(TradingRules(marketHalted = true)).current())
    }

    private companion object {
        const val PROFILE = "demo-1"
        const val QUOTE_TIME = 1_764_500_000_000L
    }
}
