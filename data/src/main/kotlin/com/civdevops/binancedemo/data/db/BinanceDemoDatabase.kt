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
 * Opens the database. The app uses [EncryptedDatabaseFactory], tests use an in-memory or plain one.
 * [create] throws `PassphraseUnavailableException` if the key is gone and `SQLiteException` if the
 * file can't be read, and both go to the recovery screen. No `fallbackToDestructiveMigration` on
 * purpose, a missing migration should crash loudly instead of wiping user data.
 */
fun interface DatabaseFactory {
    fun create(): BinanceDemoDatabase

    /** For "Start fresh". Deletes the database file and its key. */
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
