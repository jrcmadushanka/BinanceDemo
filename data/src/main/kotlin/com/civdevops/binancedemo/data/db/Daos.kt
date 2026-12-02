package com.civdevops.binancedemo.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

// DAOs only use suspend functions and Flow.

@Dao
interface ProfileDao {
    /** New row id, or -1 if the profile was already there (nothing changes). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(profile: ProfileEntity): Long

    @Query("SELECT * FROM profile WHERE id = :id")
    suspend fun get(id: String): ProfileEntity?

    @Query("SELECT * FROM profile WHERE id = :id")
    fun observe(id: String): Flow<ProfileEntity?>
}

@Dao
interface WalletDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(wallet: WalletEntity)

    @Query("SELECT * FROM wallet WHERE profileId = :profileId")
    suspend fun get(profileId: String): WalletEntity?

    @Query("SELECT * FROM wallet WHERE profileId = :profileId")
    fun observe(profileId: String): Flow<WalletEntity?>

    /** Optimistic lock: returns 0 if the stored version isn't [expectedVersion] anymore. */
    @Query(
        """
        UPDATE wallet SET usd = :usd, btc = :btc, version = :version, seal = :seal, updatedAt = :updatedAt
        WHERE profileId = :profileId AND version = :expectedVersion
        """,
    )
    @Suppress("LongParameterList") // Room can't bind object fields, so one argument per column
    suspend fun updateIfVersion(
        profileId: String,
        usd: String,
        btc: String,
        version: Long,
        seal: String?,
        updatedAt: Long,
        expectedVersion: Long,
    ): Int
}

@Dao
interface TradeDao {
    /** Returns the new `sequence`. Throws if the `id` already exists. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(trade: TradeEntity): Long

    @Query("SELECT * FROM trade WHERE id = :id")
    suspend fun findById(id: String): TradeEntity?

    @Query("SELECT * FROM trade WHERE profileId = :profileId ORDER BY sequence DESC")
    fun observeNewestFirst(profileId: String): Flow<List<TradeEntity>>

    /** All trades in order, used for the integrity replay. */
    @Query("SELECT * FROM trade WHERE profileId = :profileId ORDER BY sequence ASC")
    suspend fun ledger(profileId: String): List<TradeEntity>

    /** MAC of the newest trade (the head of the chain). */
    @Query("SELECT mac FROM trade WHERE profileId = :profileId ORDER BY sequence DESC LIMIT 1")
    suspend fun lastMac(profileId: String): String?

    @Query("DELETE FROM trade WHERE profileId = :profileId")
    suspend fun deleteForProfile(profileId: String)
}

@Dao
interface ValuationDao {
    @Upsert
    suspend fun upsert(snapshot: ValuationSnapshotEntity)

    @Query("SELECT * FROM valuation_snapshot WHERE profileId = :profileId")
    fun observe(profileId: String): Flow<ValuationSnapshotEntity?>

    @Query("DELETE FROM valuation_snapshot WHERE profileId = :profileId")
    suspend fun delete(profileId: String)
}

@Dao
interface CandleDao {
    @Upsert
    suspend fun upsert(candles: List<CandleEntity>)

    @Query("SELECT * FROM candle_cache WHERE interval = :interval ORDER BY openTime ASC")
    suspend fun load(interval: String): List<CandleEntity>

    /** Keeps only the newest [keep] candles for [interval]. */
    @Query(
        """
        DELETE FROM candle_cache WHERE interval = :interval AND openTime NOT IN (
            SELECT openTime FROM candle_cache WHERE interval = :interval ORDER BY openTime DESC LIMIT :keep
        )
        """,
    )
    suspend fun trim(interval: String, keep: Int)
}
