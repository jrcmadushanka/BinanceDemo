package com.civdevops.binancedemo.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.civdevops.binancedemo.data.db.BinanceDemoDatabase
import com.civdevops.binancedemo.data.db.DatabaseFactory
import com.civdevops.binancedemo.data.db.PlainDatabaseFactory
import com.civdevops.binancedemo.data.db.RoomCandleCache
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
import com.civdevops.binancedemo.domain.market.CandleCache
import com.civdevops.binancedemo.domain.market.ratelimit.CooldownStore
import com.civdevops.binancedemo.domain.portfolio.ValuationRepository
import com.civdevops.binancedemo.domain.profile.ProfileRepository
import com.civdevops.binancedemo.domain.session.SessionStore
import com.civdevops.binancedemo.domain.session.UiSettingsStore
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
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/** The plaintext DataStore for the rate-limit cooldown and the clock sync (no financial data). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MarketStateStore

/**
 * Which database file to open. Phase 6 replaces this module's binding with the SQLCipher factory
 * (spec §6.12); instrumented tests replace it with an in-memory database.
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabaseFactory(@ApplicationContext context: Context): DatabaseFactory = PlainDatabaseFactory(context)
}

@Module
@InstallIn(SingletonComponent::class)
object PersistenceModule {

    @Provides
    @Singleton
    fun provideDatabase(factory: DatabaseFactory): BinanceDemoDatabase = factory.create()

    @Provides
    @Singleton
    fun provideTradeStore(db: BinanceDemoDatabase, wallClock: WallClock): TradeStore = RoomTradeStore(db, wallClock)

    @Provides
    @Singleton
    fun providePortfolioRepository(db: BinanceDemoDatabase, wallClock: WallClock): PortfolioRepository =
        RoomPortfolioRepository(db, wallClock)

    @Provides
    @Singleton
    fun provideProfileRepository(db: BinanceDemoDatabase, wallClock: WallClock): ProfileRepository =
        RoomProfileRepository(db, wallClock)

    @Provides
    @Singleton
    fun provideValuationRepository(db: BinanceDemoDatabase): ValuationRepository = RoomValuationRepository(db)

    @Provides
    @Singleton
    fun provideCandleCache(db: BinanceDemoDatabase): CandleCache = RoomCandleCache(db)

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
}
