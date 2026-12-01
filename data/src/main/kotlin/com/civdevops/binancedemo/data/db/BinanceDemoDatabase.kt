package com.civdevops.binancedemo.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ProfileEntity::class,
        WalletEntity::class,
        TradeEntity::class,
        ValuationSnapshotEntity::class,
        CandleEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class BinanceDemoDatabase : RoomDatabase() {
    abstract fun profileDao(): ProfileDao

    abstract fun walletDao(): WalletDao

    abstract fun tradeDao(): TradeDao

    abstract fun valuationDao(): ValuationDao

    abstract fun candleDao(): CandleDao

    companion object {
        const val NAME = "binancedemo.db"
    }
}

/**
 * Opens the database (spec §6.12). Release and debug builds use [EncryptedDatabaseFactory]; tests use
 * an in-memory or plain database. [create] throws `PassphraseUnavailableException` when the key is
 * gone and an `SQLiteException` when the file cannot be read: both lead to the recovery screen. No
 * `fallbackToDestructiveMigration`: a missing migration must fail loudly (spec §8.2).
 */
fun interface DatabaseFactory {
    fun create(): BinanceDemoDatabase

    /** "Start fresh": deletes the database file and its key. */
    fun wipe() = Unit
}

class PlainDatabaseFactory(private val context: Context, private val name: String = BinanceDemoDatabase.NAME) :
    DatabaseFactory {
    override fun create(): BinanceDemoDatabase =
        Room.databaseBuilder(context, BinanceDemoDatabase::class.java, name).build()

    override fun wipe() {
        context.deleteDatabase(name)
    }
}
