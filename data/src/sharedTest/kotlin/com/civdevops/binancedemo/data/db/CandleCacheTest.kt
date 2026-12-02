package com.civdevops.binancedemo.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.decimal
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Candle cache keeps the newest N per interval and replaces by open time. */
@RunWith(AndroidJUnit4::class)
class CandleCacheTest {

    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        BinanceDemoDatabase::class.java,
    ).build()
    private val cache = RoomCandleCache(db, maxCandles = 3)

    @After
    fun tearDown() = db.close()

    private fun candle(minute: Long, close: String = "100.00", closed: Boolean = true) = Candle(
        openTime = minute * 60_000L,
        open = Price.parse("100.00"),
        high = Price.parse("101.00"),
        low = Price.parse("99.00"),
        close = Price.parse(close),
        volume = decimal("1.5"),
        closeTime = minute * 60_000L + 59_999L,
        closed = closed,
    )

    @Test
    fun load_isOldestFirst() = runTest {
        cache.save(CandleInterval.ONE_MINUTE, listOf(candle(3), candle(1), candle(2)))

        assertEquals(listOf(candle(1), candle(2), candle(3)), cache.load(CandleInterval.ONE_MINUTE))
    }

    @Test
    fun save_replacesACandleWithTheSameOpenTime() = runTest {
        cache.save(CandleInterval.ONE_MINUTE, listOf(candle(1, close = "100.00", closed = false)))
        cache.save(CandleInterval.ONE_MINUTE, listOf(candle(1, close = "100.50", closed = true)))

        assertEquals(listOf(candle(1, close = "100.50", closed = true)), cache.load(CandleInterval.ONE_MINUTE))
    }

    @Test
    fun save_keepsOnlyTheNewestMaximum() = runTest {
        cache.save(CandleInterval.ONE_MINUTE, (1L..5L).map { candle(it) })

        assertEquals(listOf(candle(3), candle(4), candle(5)), cache.load(CandleInterval.ONE_MINUTE))
    }

    @Test
    fun intervals_areCachedSeparately() = runTest {
        cache.save(CandleInterval.ONE_MINUTE, (1L..3L).map { candle(it) })
        cache.save(CandleInterval.ONE_HOUR, listOf(candle(10)))

        assertEquals(3, cache.load(CandleInterval.ONE_MINUTE).size)
        assertEquals(listOf(candle(10)), cache.load(CandleInterval.ONE_HOUR))
        assertTrue(cache.load(CandleInterval.ONE_DAY).isEmpty())
    }

    @Test
    fun savingNothing_keepsTheCache() = runTest {
        cache.save(CandleInterval.ONE_MINUTE, listOf(candle(1)))
        cache.save(CandleInterval.ONE_MINUTE, emptyList())

        assertEquals(listOf(candle(1)), cache.load(CandleInterval.ONE_MINUTE))
    }
}
