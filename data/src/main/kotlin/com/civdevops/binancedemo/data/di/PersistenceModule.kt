package com.civdevops.binancedemo.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.civdevops.binancedemo.data.db.DatabaseFactory
import com.civdevops.binancedemo.data.db.DatabaseHolder
import com.civdevops.binancedemo.data.db.DatabaseSource
import com.civdevops.binancedemo.data.db.EncryptedDatabaseFactory
import com.civdevops.binancedemo.data.db.RoomCandleCache
import com.civdevops.binancedemo.data.db.RoomLedgerReader
import com.civdevops.binancedemo.data.db.RoomPortfolioRepository
import com.civdevops.binancedemo.data.db.RoomProfileRepository
import com.civdevops.binancedemo.data.db.RoomTradeStore
import com.civdevops.binancedemo.data.db.RoomValuationRepository
import com.civdevops.binancedemo.data.platform.AndroidBootCounter
import com.civdevops.binancedemo.data.platform.AndroidElapsedClock
import com.civdevops.binancedemo.data.platform.SystemWallClock
import com.civdevops.binancedemo.data.platform.UuidIdGenerator
import com.civdevops.binancedemo.data.prefs.DataStoreClockStore
import com.civdevops.binancedemo.data.prefs.DataStoreCooldownStore
import com.civdevops.binancedemo.data.prefs.DataStoreSessionStore
import com.civdevops.binancedemo.data.push.PushRegistrationStore
import com.civdevops.binancedemo.data.security.KeystoreKeyProvider
import com.civdevops.binancedemo.data.security.KeystoreMacProvider
import com.civdevops.binancedemo.data.security.NoBackupSecretFile
import com.civdevops.binancedemo.data.security.PassphraseStore
import com.civdevops.binancedemo.data.security.secureRandomBytes
import com.civdevops.binancedemo.domain.integrity.IntegritySealer
import com.civdevops.binancedemo.domain.integrity.LedgerReader
import com.civdevops.binancedemo.domain.integrity.MacProvider
import com.civdevops.binancedemo.domain.market.CandleCache
import com.civdevops.binancedemo.domain.market.ratelimit.CooldownStore
import com.civdevops.binancedemo.domain.portfolio.ValuationRepository
import com.civdevops.binancedemo.domain.profile.ProfileRepository
import com.civdevops.binancedemo.domain.session.SessionStore
import com.civdevops.binancedemo.domain.session.UiSettingsStore
import com.civdevops.binancedemo.domain.startup.LocalStorage
import com.civdevops.binancedemo.domain.time.BootCounter
import com.civdevops.binancedemo.domain.time.ClockStore
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.IdGenerator
import com.civdevops.binancedemo.domain.time.WallClock
import com.civdevops.binancedemo.domain.trading.PortfolioRepository
import com.civdevops.binancedemo.domain.trading.TradeStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/** The plaintext DataStore for the rate-limit cooldown and the clock sync (no financial data). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MarketStateStore

/**
 * Which database to open: the SQLCipher database (X1, spec §6.12). Instrumented tests replace this
 * module with an in-memory database.
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabaseFactory(@ApplicationContext context: Context): DatabaseFactory {
        val passphrases = PassphraseStore(
            keys = KeystoreKeyProvider(),
            file = NoBackupSecretFile(File(context.noBackupFilesDir, NoBackupSecretFile.NAME)),
            random = ::secureRandomBytes,
        )
        return EncryptedDatabaseFactory(context, passphrases)
    }

    /** The ledger MAC keys (spec §9.4). Tests replace this module, so they never touch the Keystore. */
    @Provides
    @Singleton
    fun provideMacProvider(): MacProvider = KeystoreMacProvider()
}

@Module
@InstallIn(SingletonComponent::class)
object PersistenceModule {

    /** Opened by startup step 1 (spec §6.1), off the main thread; stores wait until it is open. */
    @Provides
    @Singleton
    fun provideDatabaseHolder(factory: DatabaseFactory, @IoDispatcher io: CoroutineDispatcher): DatabaseHolder =
        DatabaseHolder(factory, io)

    @Provides
    fun provideDatabaseSource(holder: DatabaseHolder): DatabaseSource = holder

    @Provides
    fun provideLocalStorage(holder: DatabaseHolder): LocalStorage = holder

    @Provides
    @Singleton
    fun provideTradeStore(db: DatabaseSource, wallClock: WallClock): TradeStore = RoomTradeStore(db, wallClock)

    @Provides
    @Singleton
    fun providePortfolioRepository(
        db: DatabaseSource,
        wallClock: WallClock,
        sealer: IntegritySealer,
    ): PortfolioRepository = RoomPortfolioRepository(db, wallClock, sealer)

    @Provides
    @Singleton
    fun provideProfileRepository(db: DatabaseSource, wallClock: WallClock, sealer: IntegritySealer): ProfileRepository =
        RoomProfileRepository(db, wallClock, sealer)

    @Provides
    @Singleton
    fun provideValuationRepository(db: DatabaseSource): ValuationRepository = RoomValuationRepository(db)

    @Provides
    @Singleton
    fun provideCandleCache(db: DatabaseSource): CandleCache = RoomCandleCache(db)

    @Provides
    @Singleton
    fun provideCooldownStore(@MarketStateStore store: DataStore<Preferences>): CooldownStore =
        DataStoreCooldownStore(store)

    @Provides
    @Singleton
    fun provideClockStore(@MarketStateStore store: DataStore<Preferences>): ClockStore = DataStoreClockStore(store)
}

/**
 * The cooldown and clock-sync DataStore (one file per process). Instrumented UI tests replace this
 * module: each test builds a new Hilt component, and two DataStores on one file must never be active.
 */
@Module
@InstallIn(SingletonComponent::class)
object MarketStateStoreModule {
    @Provides
    @Singleton
    @MarketStateStore
    fun provideMarketStateDataStore(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
        @IoDispatcher io: CoroutineDispatcher,
    ): DataStore<Preferences> = PreferenceDataStoreFactory.create(scope = CoroutineScope(scope.coroutineContext + io)) {
        context.preferencesDataStoreFile("market_state")
    }
}

/** Ledger sealing (spec §9.4): the sealer over the bound [MacProvider], and the reader for the full check. */
@Module
@InstallIn(SingletonComponent::class)
object IntegrityModule {
    @Provides
    @Singleton
    fun provideSealer(macs: MacProvider): IntegritySealer = IntegritySealer(macs)

    @Provides
    fun provideLedgerReader(db: DatabaseSource): LedgerReader = RoomLedgerReader(db)
}

@Module
@InstallIn(SingletonComponent::class)
object PlatformModule {
    @Provides
    fun provideWallClock(): WallClock = SystemWallClock()

    @Provides
    fun provideElapsedClock(): ElapsedClock = AndroidElapsedClock()

    @Provides
    fun provideIdGenerator(): IdGenerator = UuidIdGenerator()

    @Provides
    fun provideBootCounter(@ApplicationContext context: Context): BootCounter =
        AndroidBootCounter(context.contentResolver)
}

/** The session and UI preferences DataStore. UI tests replace this module with an in-memory store. */
@Module
@InstallIn(SingletonComponent::class)
object SessionModule {
    @Provides
    @Singleton
    fun provideSessionStore(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
        @IoDispatcher io: CoroutineDispatcher,
    ): DataStoreSessionStore = DataStoreSessionStore(
        PreferenceDataStoreFactory.create(scope = CoroutineScope(scope.coroutineContext + io)) {
            context.preferencesDataStoreFile("session")
        },
    )

    @Provides
    fun provideSession(store: DataStoreSessionStore): SessionStore = store

    @Provides
    fun provideUiSettings(store: DataStoreSessionStore): UiSettingsStore = store

    @Provides
    fun providePushRegistration(store: DataStoreSessionStore): PushRegistrationStore = store
}
