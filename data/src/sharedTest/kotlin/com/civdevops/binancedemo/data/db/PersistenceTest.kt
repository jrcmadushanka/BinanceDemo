package com.civdevops.binancedemo.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.portfolio.ValuationSnapshot
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.testing.FakeClock
import com.civdevops.binancedemo.domain.testing.testMonitor
import com.civdevops.binancedemo.domain.testing.testSealer
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.trading.Fill
import com.civdevops.binancedemo.domain.trading.OrderError
import com.civdevops.binancedemo.domain.trading.OrderRequest
import com.civdevops.binancedemo.domain.trading.OrderResult
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrderUseCase
import com.civdevops.binancedemo.domain.trading.PlaceOrderCommand
import com.civdevops.binancedemo.domain.trading.Quote
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.TradingRules
import com.civdevops.binancedemo.domain.trading.Wallet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Spec §11.2 persistence 1–7 on Room (Robolectric's native SQLite), in memory. */
@RunWith(AndroidJUnit4::class)
class PersistenceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = FakeClock()
    private val sealer = testSealer()
    private lateinit var db: BinanceDemoDatabase
    private lateinit var profiles: RoomProfileRepository
    private lateinit var portfolio: RoomPortfolioRepository
    private lateinit var valuations: RoomValuationRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, BinanceDemoDatabase::class.java).build()
        profiles = RoomProfileRepository(db, clock, sealer)
        portfolio = RoomPortfolioRepository(db, clock, sealer)
        valuations = RoomValuationRepository(db)
    }

    @After
    fun tearDown() = db.close()

    private fun newUseCase() = PlaceMarketOrderUseCase(
        store = RoomTradeStore(db, clock),
        valuations = valuations,
        rules = { TradingRules() },
        serverClock = ServerClock(clock, clock),
        elapsedClock = clock,
        sealer = sealer,
        integrity = testMonitor(sealer),
    )

    private val placeOrder by lazy { newUseCase() }

    private fun profile(id: String = A, initialUsd: String = "10000.00") =
        Profile(id, ProfileType.DEMO, "Demo", Usd.parse(initialUsd), createdAt = 1_764_400_000_000L)

    private fun quote() = Quote(Price.parse("65210.45"), 42L, 1_764_500_000_000L, clock.elapsedMillis())

    private fun buy(spend: String, id: String, profileId: String = A) =
        PlaceOrderCommand(profileId, id, OrderRequest.Buy(Usd.parse(spend)), quote())

    private fun sell(qty: String, id: String, profileId: String = A) =
        PlaceOrderCommand(profileId, id, OrderRequest.Sell(Btc.parse(qty)), quote())

    private suspend fun wallet(id: String = A) = portfolio.observeWallet(id).first()

    private suspend fun trades(id: String = A) = portfolio.observeTrades(id).first()

    private fun OrderResult.filled(): Fill =
        (this as? OrderResult.Filled)?.fill ?: throw AssertionError("expected a fill, got $this")

    // 1. Profile creation seeds one wallet; creating it again is a no-op.
    @Test
    fun createProfile_seedsItsWallet_once() = runTest {
        assertTrue(profiles.createIfAbsent(profile(initialUsd = "1000.00")))
        assertEquals(Wallet(A, Usd.parse("1000.00"), Btc.ZERO, 0), wallet())

        // A later credit change only affects new profiles (spec §3 #11).
        assertFalse(profiles.createIfAbsent(profile(initialUsd = "10000.00")))
        assertEquals(Wallet(A, Usd.parse("1000.00"), Btc.ZERO, 0), wallet())
        assertEquals(Usd.parse("1000.00"), profiles.observeProfile(A).first()?.initialUsd)
    }

    @Test
    fun unknownProfile_hasNoWalletOrProfile() = runTest {
        assertNull(wallet("nobody"))
        assertNull(profiles.observeProfile("nobody").first())
    }

    // 2. Wallet and trade are written together.
    @Test
    fun order_writesWalletTradeAndSnapshot() = runTest {
        profiles.createIfAbsent(profile())

        val fill = placeOrder(buy("1000", "o-1")).filled()

        val after = Wallet(A, Usd.parse("9000.00"), Btc.parse("0.01533496"), 1)
        assertEquals(after, fill.walletAfter)
        assertEquals(after, wallet())
        val trade = trades().single()
        assertEquals("o-1", trade.id)
        assertEquals(Side.BUY, trade.side)
        assertEquals(Usd.parse("10000.00"), trade.usdBefore)
        assertEquals(Btc.parse("0.01533496"), trade.btcAfter)
        assertEquals(42L, trade.aggTradeId)
        assertEquals(1L, trade.walletVersion)
        assertEquals(Usd.parse("9999.99"), valuations.observe(A).first()?.totalUsd)
    }

    // 2. An injected failure after the wallet write rolls both back.
    @Test
    fun failureAfterTheWalletWrite_rollsBackBoth() = runTest {
        profiles.createIfAbsent(profile())
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_trade_insert BEFORE INSERT ON trade BEGIN SELECT RAISE(ABORT, 'injected'); END",
        )

        val result = placeOrder(buy("1000", "o-1"))

        assertEquals(OrderResult.Rejected(OrderError.Persistence), result)
        assertEquals(Wallet(A, Usd.parse("10000.00"), Btc.ZERO, 0), wallet())
        assertTrue(trades().isEmpty())
        assertNull(valuations.observe(A).first())
    }

    // 3. A duplicate clientOrderId returns the existing fill; balances change once.
    @Test
    fun duplicateClientOrderId_returnsTheExistingFill() = runTest {
        profiles.createIfAbsent(profile())
        val command = buy("1000", "o-1")

        val first = placeOrder(command).filled()
        val second = placeOrder(command).filled()

        assertEquals(first, second)
        assertEquals(1, trades().size)
        assertEquals(Wallet(A, Usd.parse("9000.00"), Btc.parse("0.01533496"), 1), wallet())
    }

    @Test
    fun uniqueTradeId_isTheDatabaseBackstop() = runTest {
        profiles.createIfAbsent(profile())
        placeOrder(buy("1000", "o-1"))
        val copy = trades().single().copy(sequence = 0)

        val thrown = runCatching { RoomTradeStore(db, clock).transaction { insertTrade(copy) } }

        assertTrue(thrown.exceptionOrNull() is android.database.sqlite.SQLiteConstraintException)
        assertEquals(1, trades().size)
    }

    // 4. Two concurrent orders where the balance covers one: exactly one succeeds. Two use-case
    // instances (no shared mutex) so the database transaction alone has to hold the line.
    @Test
    fun concurrentOrders_onlyOneFits() = runBlocking<Unit> {
        profiles.createIfAbsent(profile(initialUsd = "1500.00"))
        val first = newUseCase()
        val second = newUseCase()

        val results = listOf(
            async(Dispatchers.Default) { first(buy("1000", "o-1")) },
            async(Dispatchers.Default) { second(buy("1000", "o-2")) },
        ).awaitAll()

        assertEquals(1, results.count { it is OrderResult.Filled })
        assertEquals(
            listOf(OrderError.InsufficientUsd),
            results.filterIsInstance<OrderResult.Rejected>().map { it.error },
        )
        assertEquals(Usd.parse("500.00"), wallet()?.usd)
        assertEquals(1, trades().size)
    }

    @Test
    fun staleWalletVersion_isNotWritten() = runTest {
        profiles.createIfAbsent(profile())
        val newer = Wallet(A, Usd.parse("1.00"), Btc.ZERO, 5)

        val written = RoomTradeStore(db, clock).transaction { updateWallet(newer, expectedVersion = 3, seal = null) }

        assertFalse(written)
        assertEquals(Wallet(A, Usd.parse("10000.00"), Btc.ZERO, 0), wallet())
    }

    // 6. Profile isolation: A's trades are never visible under B.
    @Test
    fun profiles_areIsolated() = runTest {
        profiles.createIfAbsent(profile(A))
        profiles.createIfAbsent(profile(B, initialUsd = "500.00"))

        placeOrder(buy("1000", "o-1", profileId = A))

        assertEquals(1, trades(A).size)
        assertTrue(trades(B).isEmpty())
        assertEquals(Wallet(B, Usd.parse("500.00"), Btc.ZERO, 0), wallet(B))
        assertNull(valuations.observe(B).first())
    }

    @Test
    fun trades_areNewestFirst() = runTest {
        profiles.createIfAbsent(profile())
        placeOrder(buy("1000", "o-1"))
        placeOrder(sell("0.01", "o-2"))
        placeOrder(buy("50", "o-3"))

        assertEquals(listOf("o-3", "o-2", "o-1"), trades().map(Trade::id))
        assertEquals(listOf(3L, 2L, 1L), trades().map(Trade::sequence))
    }

    // 7. Reset: atomic, re-seeded, and the version keeps increasing.
    @Test
    fun reset_reseedsTheWallet_andClearsTheLedgerAndSnapshot() = runTest {
        profiles.createIfAbsent(profile(A, initialUsd = "2000.00"))
        profiles.createIfAbsent(profile(B))
        placeOrder(buy("1000", "o-1", profileId = A))
        placeOrder(sell("0.005", "o-2", profileId = A))
        placeOrder(buy("100", "o-3", profileId = B))

        assertTrue(portfolio.resetPortfolio(A))

        assertEquals(Wallet(A, Usd.parse("2000.00"), Btc.ZERO, 3), wallet(A))
        assertTrue(trades(A).isEmpty())
        assertNull(valuations.observe(A).first())
        // B is untouched.
        assertEquals(1, trades(B).size)
        assertEquals(1L, wallet(B)?.version)

        // The same clientOrderId can trade again after a reset: the old row is gone.
        placeOrder(buy("1000", "o-1", profileId = A)).filled()
    }

    @Test
    fun reset_ofAnUnknownProfile_isFalse() = runTest {
        assertFalse(portfolio.resetPortfolio("nobody"))
    }

    @Test
    fun valuation_upsertReplacesTheSnapshot() = runTest {
        profiles.createIfAbsent(profile())
        val first = ValuationSnapshot(A, Price.parse("60000.00"), 1L, Usd.parse("10000.00"), 2L)
        val second = first.copy(price = Price.parse("61000.00"), savedAt = 3L)

        valuations.save(first)
        valuations.save(second)

        assertEquals(second, valuations.observe(A).first())
    }

    private companion object {
        const val A = "profile-a"
        const val B = "profile-b"
    }
}
