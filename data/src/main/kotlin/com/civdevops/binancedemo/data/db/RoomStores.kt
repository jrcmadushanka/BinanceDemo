package com.civdevops.binancedemo.data.db

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import com.civdevops.binancedemo.domain.market.BINANCE_CHART_MAX_CACHED_CANDLES
import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.CandleCache
import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.portfolio.ValuationRepository
import com.civdevops.binancedemo.domain.portfolio.ValuationSnapshot
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.profile.ProfileRepository
import com.civdevops.binancedemo.domain.time.WallClock
import com.civdevops.binancedemo.domain.trading.PortfolioRepository
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.TradeStore
import com.civdevops.binancedemo.domain.trading.TradeTransaction
import com.civdevops.binancedemo.domain.trading.Wallet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * Runs [block] in one IMMEDIATE write transaction. If it throws, everything it wrote is rolled back
 * and the exception propagates. Uses the Room 3–ready connection API rather than `withTransaction`.
 */
internal suspend fun <R> BinanceDemoDatabase.writeTransaction(block: suspend () -> R): R =
    useWriterConnection { transactor -> transactor.immediateTransaction { block() } }

/**
 * Where a store gets its database: [DatabaseHolder] in the app (it waits until startup has opened the
 * encrypted file), or an already-open database in tests.
 */
fun interface DatabaseSource {
    suspend fun get(): BinanceDemoDatabase

    companion object {
        fun of(db: BinanceDemoDatabase) = DatabaseSource { db }
    }
}

/** A flow over the database once it is open. */
private fun <T> DatabaseSource.observe(block: (BinanceDemoDatabase) -> Flow<T>): Flow<T> =
    flow { emitAll(block(get())) }

/** The order path's storage (spec §8.3). No network access here (spec §3 #8). */
class RoomTradeStore(private val source: DatabaseSource, private val wallClock: WallClock) : TradeStore {

    constructor(db: BinanceDemoDatabase, wallClock: WallClock) : this(DatabaseSource.of(db), wallClock)

    override suspend fun <R> transaction(block: suspend TradeTransaction.() -> R): R {
        val db = source.get()
        return db.writeTransaction { RoomTradeTransaction(db).block() }
    }

    private inner class RoomTradeTransaction(private val db: BinanceDemoDatabase) : TradeTransaction {
        override suspend fun findTrade(clientOrderId: String): Trade? =
            db.tradeDao().findById(clientOrderId)?.toDomain()

        override suspend fun wallet(profileId: String): Wallet? = db.walletDao().get(profileId)?.toDomain()

        override suspend fun updateWallet(wallet: Wallet, expectedVersion: Long): Boolean =
            db.walletDao().updateIfVersion(
                profileId = wallet.profileId,
                usd = wallet.usd.toPlain(),
                btc = wallet.btc.toPlain(),
                version = wallet.version,
                updatedAt = wallClock.nowMillis(),
                expectedVersion = expectedVersion,
            ) == 1

        override suspend fun insertTrade(trade: Trade): Long = db.tradeDao().insert(trade.toEntity())
    }
}

class RoomProfileRepository(private val source: DatabaseSource, private val wallClock: WallClock) :
    ProfileRepository {

    constructor(db: BinanceDemoDatabase, wallClock: WallClock) : this(DatabaseSource.of(db), wallClock)

    override fun observeProfile(profileId: String): Flow<Profile?> =
        source.observe { db -> db.profileDao().observe(profileId).map { it?.toDomain() } }

    override suspend fun createIfAbsent(profile: Profile): Boolean {
        val db = source.get()
        return db.writeTransaction { seed(db, profile) }
    }

    private suspend fun seed(db: BinanceDemoDatabase, profile: Profile): Boolean {
        val created = db.profileDao().insertIfAbsent(profile.toEntity()) != -1L
        if (created) {
            val seed = Wallet(profile.id, profile.initialUsd, Btc.ZERO, version = 0)
            db.walletDao().insert(seed.toEntity(updatedAt = wallClock.nowMillis()))
        }
        return created
    }
}

class RoomPortfolioRepository(private val source: DatabaseSource, private val wallClock: WallClock) :
    PortfolioRepository {

    constructor(db: BinanceDemoDatabase, wallClock: WallClock) : this(DatabaseSource.of(db), wallClock)

    override fun observeWallet(profileId: String): Flow<Wallet?> =
        source.observe { db -> db.walletDao().observe(profileId).map { it?.toDomain() } }

    override fun observeTrades(profileId: String): Flow<List<Trade>> = source.observe { db ->
        db.tradeDao().observeNewestFirst(profileId).map { rows -> rows.map { it.toDomain() } }
    }

    override suspend fun resetPortfolio(profileId: String): Boolean {
        val db = source.get()
        return db.writeTransaction { reset(db, profileId) }
    }

    private suspend fun reset(db: BinanceDemoDatabase, profileId: String): Boolean {
        val profile = db.profileDao().get(profileId)?.toDomain()
        val wallet = db.walletDao().get(profileId)
        return if (profile == null || wallet == null) {
            false
        } else {
            db.tradeDao().deleteForProfile(profileId)
            db.valuationDao().delete(profileId)
            val reset = db.walletDao().updateIfVersion(
                profileId = profileId,
                usd = profile.initialUsd.toPlain(),
                btc = Btc.ZERO.toPlain(),
                version = wallet.version + 1,
                updatedAt = wallClock.nowMillis(),
                expectedVersion = wallet.version,
            )
            check(reset == 1) { "wallet $profileId changed during the reset" }
            true
        }
    }
}

class RoomValuationRepository(private val source: DatabaseSource) : ValuationRepository {
    constructor(db: BinanceDemoDatabase) : this(DatabaseSource.of(db))

    override fun observe(profileId: String): Flow<ValuationSnapshot?> =
        source.observe { db -> db.valuationDao().observe(profileId).map { it?.toDomain() } }

    override suspend fun save(snapshot: ValuationSnapshot) = source.get().valuationDao().upsert(snapshot.toEntity())
}

class RoomCandleCache(
    private val source: DatabaseSource,
    private val maxCandles: Int = BINANCE_CHART_MAX_CACHED_CANDLES,
) : CandleCache {

    constructor(db: BinanceDemoDatabase, maxCandles: Int = BINANCE_CHART_MAX_CACHED_CANDLES) :
        this(DatabaseSource.of(db), maxCandles)

    override suspend fun load(interval: CandleInterval): List<Candle> =
        source.get().candleDao().load(interval.code).map { it.toDomain() }

    override suspend fun save(interval: CandleInterval, candles: List<Candle>) {
        if (candles.isEmpty()) return
        val db = source.get()
        db.writeTransaction {
            db.candleDao().upsert(candles.map { it.toEntity(interval) })
            db.candleDao().trim(interval.code, maxCandles)
        }
    }
}
