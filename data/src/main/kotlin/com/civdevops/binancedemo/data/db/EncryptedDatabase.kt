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
 * The SQLCipher database (X1, spec §6.12). The passphrase is unwrapped, handed to SQLCipher in its
 * raw-key form, the database is opened at once (so the key is checked here, not on some later query),
 * and then both arrays are zeroed. Write-ahead logging is off, so SQLCipher keeps a single connection
 * and never needs the passphrase again for this process.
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
                // Opens the file now: a wrong key or a corrupt file throws here, in startup step 1.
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
 * Owns the open database (spec §6.1 step 1). Stores wait in [get] until it is open, so nothing
 * opens the database on the main thread or before startup. A failure is never repaired here: it is
 * reported as [StorageStatus.NeedsRecovery] until the user chooses [startFresh].
 */
class DatabaseHolder(private val factory: DatabaseFactory, private val io: CoroutineDispatcher) :
    LocalStorage,
    DatabaseSource {

    private val database = MutableStateFlow<BinanceDemoDatabase?>(null)
    private val state = MutableStateFlow<StorageStatus>(StorageStatus.Opening)
    private val mutex = Mutex()

    override val status: StateFlow<StorageStatus> = state.asStateFlow()

    /** The open database; suspends until startup has opened it. */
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
        // SQLCipher reports a wrong key or a corrupt file as an SQLiteException on open.
        StorageStatus.NeedsRecovery(RecoveryReason.UNREADABLE)
    }

    companion object {
        /** A holder around an already-open database (tests). */
        fun of(db: BinanceDemoDatabase, io: CoroutineDispatcher): DatabaseHolder = DatabaseHolder({ db }, io).also {
            it.database.value = db
            it.state.value = StorageStatus.Ready
        }
    }
}
