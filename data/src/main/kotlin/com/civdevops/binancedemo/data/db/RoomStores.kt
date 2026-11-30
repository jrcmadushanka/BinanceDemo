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
import kotlinx.coroutines.flow.map

/**
 * Runs [block] in one IMMEDIATE write transaction. If it throws, everything it wrote is rolled back
 * and the exception propagates. Uses the Room 3–ready connection API rather than `withTransaction`.
 */
internal suspend fun <R> BinanceDemoDatabase.writeTransaction(block: suspend () -> R): R =
    useWriterConnection { transactor -> transactor.immediateTransaction { block() } }

/** The order path's storage (spec §8.3). No network access here (spec §3 #8). */
class RoomTradeStore(private val db: BinanceDemoDatabase, private val wallClock: WallClock) : TradeStore {

    override suspend fun <R> transaction(block: suspend TradeTransaction.() -> R): R =
        db.writeTransaction { RoomTradeTransaction().block() }

    private inner class RoomTradeTransaction : TradeTransaction {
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

class RoomProfileRepository(private val db: BinanceDemoDatabase, private val wallClock: WallClock) :
    ProfileRepository {

    override fun observeProfile(profileId: String): Flow<Profile?> =
        db.profileDao().observe(profileId).map { it?.toDomain() }

    override suspend fun createIfAbsent(profile: Profile): Boolean = db.writeTransaction {
        val created = db.profileDao().insertIfAbsent(profile.toEntity()) != -1L
        if (created) {
            val seed = Wallet(profile.id, profile.initialUsd, Btc.ZERO, version = 0)
            db.walletDao().insert(seed.toEntity(updatedAt = wallClock.nowMillis()))
        }
        created
    }
}

class RoomPortfolioRepository(private val db: BinanceDemoDatabase, private val wallClock: WallClock) :
    PortfolioRepository {

    override fun observeWallet(profileId: String): Flow<Wallet?> =
        db.walletDao().observe(profileId).map { it?.toDomain() }

    override fun observeTrades(profileId: String): Flow<List<Trade>> =
        db.tradeDao().observeNewestFirst(profileId).map { rows -> rows.map { it.toDomain() } }

    override suspend fun resetPortfolio(profileId: String): Boolean = db.writeTransaction {
        val profile = db.profileDao().get(profileId)?.toDomain()
        val wallet = db.walletDao().get(profileId)
        if (profile == null || wallet == null) {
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

class RoomValuationRepository(private val db: BinanceDemoDatabase) : ValuationRepository {
    override fun observe(profileId: String): Flow<ValuationSnapshot?> =
        db.valuationDao().observe(profileId).map { it?.toDomain() }

    override suspend fun save(snapshot: ValuationSnapshot) = db.valuationDao().upsert(snapshot.toEntity())
}

class RoomCandleCache(
    private val db: BinanceDemoDatabase,
    private val maxCandles: Int = BINANCE_CHART_MAX_CACHED_CANDLES,
) : CandleCache {

    override suspend fun load(interval: CandleInterval): List<Candle> =
        db.candleDao().load(interval.code).map { it.toDomain() }

    override suspend fun save(interval: CandleInterval, candles: List<Candle>) {
        if (candles.isEmpty()) return
        db.writeTransaction {
            db.candleDao().upsert(candles.map { it.toEntity(interval) })
            db.candleDao().trim(interval.code, maxCandles)
        }
    }
}
