package com.civdevops.binancedemo.data.db

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import com.civdevops.binancedemo.data.security.PassphraseStore
import com.civdevops.binancedemo.data.security.PassphraseUnavailableException
import com.civdevops.binancedemo.domain.startup.LocalStorage
import com.civdevops.binancedemo.domain.startup.RecoveryReason
import com.civdevops.binancedemo.domain.startup.StorageStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * SQLCipher database. We unwrap the passphrase, pass it to SQLCipher as a raw key, open the
 * database straight away (so a bad key fails here and not on some random query later) and then zero
 * both arrays. WAL is turned off so SQLCipher keeps one connection and doesn't need the passphrase
 * again.
 */
class EncryptedDatabaseFactory(
    private val context: Context,
    private val passphrases: PassphraseStore,
    private val name: String = BinanceDemoDatabase.NAME,
) : DatabaseFactory {

    override fun create(): BinanceDemoDatabase {
        System.loadLibrary(NATIVE_LIBRARY)
        val databaseExists = context.getDatabasePath(name).exists()
        return passphrases.withRawKey(databaseExists) { key ->
            val database = Room.databaseBuilder(context, BinanceDemoDatabase::class.java, name)
                .openHelperFactory(SupportOpenHelperFactory(key))
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                .build()
            try {
                // Actually opens the file now, so a wrong key or corrupt file throws here during
                // startup.
                database.openHelper.writableDatabase
                database
            } catch (
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                database.close()
                throw e
            }
        }
    }

    override fun wipe() {
        context.deleteDatabase(name)
        passphrases.reset()
    }

    private companion object {
        const val NATIVE_LIBRARY = "sqlcipher"
    }
}

/**
 * Holds the open database. Stores wait in [get] until it's open, so nothing opens the database on
 * the main thread or before startup. We never try to fix a failure here, we report
 * [StorageStatus.NeedsRecovery] until the user picks [startFresh].
 */
class DatabaseHolder(private val factory: DatabaseFactory, private val io: CoroutineDispatcher) :
    LocalStorage,
    DatabaseSource {

    private val database = MutableStateFlow<BinanceDemoDatabase?>(null)
    private val state = MutableStateFlow<StorageStatus>(StorageStatus.Opening)
    private val mutex = Mutex()

    override val status: StateFlow<StorageStatus> = state.asStateFlow()

    /** Suspends until startup has opened the database. */
    override suspend fun get(): BinanceDemoDatabase = database.filterNotNull().first()

    override suspend fun open(): StorageStatus = mutex.withLock {
        if (database.value != null) return@withLock StorageStatus.Ready
        val result = withContext(io) { tryCreate() }
        state.value = result
        result
    }

    override suspend fun startFresh(): StorageStatus = mutex.withLock {
        withContext(io) {
            database.value?.close()
            database.value = null
            factory.wipe()
        }
        val result = withContext(io) { tryCreate() }
        state.value = result
        result
    }

    private fun tryCreate(): StorageStatus = try {
        database.value = factory.create()
        StorageStatus.Ready
    } catch (e: CancellationException) {
        throw e
    } catch (
        @Suppress("SwallowedException") e: PassphraseUnavailableException,
    ) {
        StorageStatus.NeedsRecovery(RecoveryReason.KEY_UNAVAILABLE)
    } catch (
        @Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception,
    ) {
        // SQLCipher throws SQLiteException on open for a wrong key or a corrupt file.
        StorageStatus.NeedsRecovery(RecoveryReason.UNREADABLE)
    }

    companion object {
        /** Wraps a database that's already open (for tests). */
        fun of(db: BinanceDemoDatabase, io: CoroutineDispatcher): DatabaseHolder = DatabaseHolder({ db }, io).also {
            it.database.value = db
            it.state.value = StorageStatus.Ready
        }
    }
}
