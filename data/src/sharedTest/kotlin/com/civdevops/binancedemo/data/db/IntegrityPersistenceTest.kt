package com.civdevops.binancedemo.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.civdevops.binancedemo.domain.integrity.IntegrityFailure
import com.civdevops.binancedemo.domain.integrity.IntegrityMonitor
import com.civdevops.binancedemo.domain.integrity.IntegrityStatus
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.testing.FakeClock
import com.civdevops.binancedemo.domain.testing.testSealer
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.trading.OrderError
import com.civdevops.binancedemo.domain.trading.OrderRequest
import com.civdevops.binancedemo.domain.trading.OrderResult
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrderUseCase
import com.civdevops.binancedemo.domain.trading.PlaceOrderCommand
import com.civdevops.binancedemo.domain.trading.Quote
import com.civdevops.binancedemo.domain.trading.TradingRules
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec §11.2 persistence 8: a raw SQL edit to the ledger → `IntegrityLocked`, trading refused, history
 * still readable; a reset is the way out. Runs on Robolectric and on a device.
 */
@RunWith(AndroidJUnit4::class)
class IntegrityPersistenceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = FakeClock()
    private val sealer = testSealer()
    private lateinit var db: BinanceDemoDatabase
    private lateinit var portfolio: RoomPortfolioRepository
    private lateinit var monitor: IntegrityMonitor
    private lateinit var placeOrder: PlaceMarketOrderUseCase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, BinanceDemoDatabase::class.java).build()
        portfolio = RoomPortfolioRepository(db, clock, sealer)
        monitor = IntegrityMonitor(RoomLedgerReader(DatabaseSource.of(db)), sealer)
        placeOrder = PlaceMarketOrderUseCase(
            store = RoomTradeStore(db, clock),
            valuations = RoomValuationRepository(db),
            rules = { TradingRules() },
            serverClock = ServerClock(clock, clock),
            elapsedClock = clock,
            sealer = sealer,
            integrity = monitor,
        )
    }

    @After
    fun tearDown() = db.close()

    private suspend fun seedAndTrade() {
        RoomProfileRepository(db, clock, sealer).createIfAbsent(
            Profile(A, ProfileType.DEMO, "Demo", Usd.parse("10000.00"), createdAt = 1L),
        )
        assertTrue(buy("o-1") is OrderResult.Filled)
        assertTrue(buy("o-2") is OrderResult.Filled)
    }

    private suspend fun buy(id: String): OrderResult {
        val quote = Quote(Price.parse("60000.00"), 1L, 1_764_500_000_000L, clock.elapsedMillis())
        return placeOrder(PlaceOrderCommand(A, id, OrderRequest.Buy(Usd.parse("1000.00")), quote))
    }

    private fun rawSql(sql: String) = db.openHelper.writableDatabase.execSQL(sql)

    @Test
    fun theSeedAndEveryTrade_areSealed() = runTest {
        seedAndTrade()

        assertNotNull(db.walletDao().get(A)?.seal)
        assertTrue(db.tradeDao().ledger(A).all { it.mac != null })
        assertEquals(IntegrityStatus.Ok, monitor.verify(A))
    }

    @Test
    fun aRawSqlWalletEdit_locksTrading_andKeepsHistoryReadable() = runTest {
        seedAndTrade()
        rawSql("UPDATE wallet SET usd = '99999.00' WHERE profileId = '$A'")

        assertEquals(IntegrityStatus.Locked(IntegrityFailure.REPLAY_MISMATCH), monitor.verify(A))
        assertEquals(OrderResult.Rejected(OrderError.IntegrityLocked), buy("o-3"))
        assertEquals(2, portfolio.observeTrades(A).first().size)
    }

    @Test
    fun aRawSqlTradeEdit_isDetected_beforeTheNextTrade() = runTest {
        seedAndTrade()
        rawSql("UPDATE trade SET notional = '1.00' WHERE id = 'o-1'")

        assertEquals(IntegrityStatus.Locked(IntegrityFailure.TRADE_CHAIN), monitor.verify(A))
        assertEquals(OrderResult.Rejected(OrderError.IntegrityLocked), buy("o-3"))
    }

    @Test
    fun aDeletedTradeRow_isDetected() = runTest {
        seedAndTrade()
        rawSql("DELETE FROM trade WHERE id = 'o-1'")

        assertEquals(IntegrityStatus.Locked(IntegrityFailure.TRADE_CHAIN), monitor.verify(A))
    }

    @Test
    fun anAmountThisAppCouldNotWrite_locksAsUnreadable() = runTest {
        seedAndTrade()
        rawSql("UPDATE trade SET qty = '0.000000001' WHERE id = 'o-1'")

        assertEquals(IntegrityStatus.Locked(IntegrityFailure.UNREADABLE), monitor.verify(A))
    }

    @Test
    fun aReset_isTheWayOut() = runTest {
        seedAndTrade()
        rawSql("UPDATE wallet SET btc = '5.00000000' WHERE profileId = '$A'")
        monitor.verify(A)
        assertTrue(monitor.isLocked(A))

        assertTrue(portfolio.resetPortfolio(A))

        assertEquals(IntegrityStatus.Ok, monitor.verify(A))
        assertTrue(buy("o-4") is OrderResult.Filled)
        assertEquals(IntegrityStatus.Ok, monitor.verify(A))
    }

    private companion object {
        const val A = "a"
    }
}
