package com.civdevops.binancedemo.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.civdevops.binancedemo.core.testing.fakes.FakeAppForeground
import com.civdevops.binancedemo.core.testing.fakes.FakeConnectivityMonitor
import com.civdevops.binancedemo.core.testing.fakes.FakeMarketFeed
import com.civdevops.binancedemo.core.testing.fakes.FakeStartupProbe
import com.civdevops.binancedemo.core.testing.fakes.InMemoryUiSettings
import com.civdevops.binancedemo.data.di.ApplicationScope
import com.civdevops.binancedemo.data.di.DeviceStateModule
import com.civdevops.binancedemo.data.di.HistoryCandlesModule
import com.civdevops.binancedemo.data.di.MarketRepositoryModule
import com.civdevops.binancedemo.data.di.MarketStateStore
import com.civdevops.binancedemo.data.di.MarketStateStoreModule
import com.civdevops.binancedemo.data.di.SessionModule
import com.civdevops.binancedemo.data.di.StartupProbeModule
import com.civdevops.binancedemo.data.push.PushRegistrationStore
import com.civdevops.binancedemo.domain.auth.AuthRepository
import com.civdevops.binancedemo.domain.config.ConfigRepository
import com.civdevops.binancedemo.domain.config.ConfigStartup
import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import com.civdevops.binancedemo.domain.diagnostics.CrashReporter
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.network.AppForeground
import com.civdevops.binancedemo.domain.network.ConnectivityMonitor
import com.civdevops.binancedemo.domain.portfolio.HistoryCandleSource
import com.civdevops.binancedemo.domain.security.DeviceRisk
import com.civdevops.binancedemo.domain.security.DeviceRiskDetector
import com.civdevops.binancedemo.domain.session.SessionStore
import com.civdevops.binancedemo.domain.session.UiSettingsStore
import com.civdevops.binancedemo.domain.startup.StartupProbe
import com.civdevops.binancedemo.domain.testing.FakeAuthRepository
import com.civdevops.binancedemo.domain.testing.InMemorySessionStore
import com.civdevops.binancedemo.domain.testing.RecordingCrashReporter
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.feature.auth.GoogleIdTokenSource
import com.civdevops.binancedemo.feature.security.AppVersion
import dagger.Module
import dagger.Provides
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import java.util.UUID
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/** Screens read a market the test drives (spec §11.3). The real stream still runs, on offline transports. */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [MarketRepositoryModule::class])
object TestMarketModule {
    @Provides
    @Singleton
    fun provideFeed(elapsed: ElapsedClock): FakeMarketFeed = FakeMarketFeed(elapsed)

    @Provides
    fun provideMarket(feed: FakeMarketFeed): MarketRepository = feed
}

@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [DeviceStateModule::class])
object TestDeviceStateModule {
    @Provides
    @Singleton
    fun provideConnectivity(): FakeConnectivityMonitor = FakeConnectivityMonitor()

    @Provides
    fun bindConnectivity(fake: FakeConnectivityMonitor): ConnectivityMonitor = fake

    @Provides
    @Singleton
    fun provideForeground(): AppForeground = FakeAppForeground()
}

/** A fresh, signed-out session for every test. */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [SessionModule::class])
object TestSessionModule {
    @Provides
    @Singleton
    fun provideSession(): SessionStore = InMemorySessionStore()

    @Provides
    @Singleton
    fun provideUiSettings(): UiSettingsStore = InMemoryUiSettings()

    @Provides
    fun providePushRegistration(): PushRegistrationStore = PushRegistrationStore {}
}

@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [ConfigModule::class])
object TestConfigModule {
    @Provides
    @Singleton
    fun provideStaticConfig(): StaticConfigRepository = StaticConfigRepository()

    @Provides
    fun bindConfig(config: StaticConfigRepository): ConfigRepository = config

    @Provides
    fun provideConfigStartup(): ConfigStartup = ConfigStartup {}
}

/** Firebase is replaced by fakes (spec §11.3): accounts live in memory, Google returns a scripted token. */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [AuthModule::class])
object TestAuthModule {
    @Provides
    @Singleton
    fun provideFakeAuth(): FakeAuthRepository = FakeAuthRepository()

    @Provides
    fun bindAuth(fake: FakeAuthRepository): AuthRepository = fake

    @Provides
    @Singleton
    fun provideFakeGoogle(): FakeGoogleSignIn = FakeGoogleSignIn()

    @Provides
    fun bindGoogle(fake: FakeGoogleSignIn): GoogleIdTokenSource = fake
}

@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [DiagnosticsModule::class])
object TestDiagnosticsModule {
    @Provides
    @Singleton
    fun provideReporter(): RecordingCrashReporter = RecordingCrashReporter()

    @Provides
    fun bindReporter(reporter: RecordingCrashReporter): CrashReporter = reporter
}

@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [StartupProbeModule::class])
object TestStartupProbeModule {
    @Provides
    @Singleton
    fun provideFakeProbe(): FakeStartupProbe = FakeStartupProbe()

    @Provides
    fun bindProbe(probe: FakeStartupProbe): StartupProbe = probe
}

/**
 * A fresh market-state file per test. Each test builds a new Hilt component in the same process, and
 * the previous test's DataStore is still active: two DataStores on one file must never exist.
 */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [MarketStateStoreModule::class])
object TestMarketStateStoreModule {
    @Provides
    @Singleton
    @MarketStateStore
    fun provideMarketStateDataStore(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
    ): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = CoroutineScope(scope.coroutineContext + Dispatchers.IO)) {
            context.preferencesDataStoreFile("market_state_test_${UUID.randomUUID()}")
        }
}

/** Device risk the test sets; by default none, so the Home banner never covers other scenarios. */
class FakeDeviceRisk(var risk: DeviceRisk = DeviceRisk.NONE) : DeviceRiskDetector {
    override suspend fun detect(): DeviceRisk = risk
}

@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [SecurityModule::class])
object TestSecurityModule {
    @Provides
    @Singleton
    fun provideFakeDeviceRisk(): FakeDeviceRisk = FakeDeviceRisk()

    @Provides
    fun provideDeviceRiskDetector(fake: FakeDeviceRisk): DeviceRiskDetector = fake

    @Provides
    fun provideAppVersion(): AppVersion = AppVersion(1)
}

/** Portfolio history klines the test scripts; never reaches Binance (spec §6.13 UI tests). */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [HistoryCandlesModule::class])
object TestHistoryCandlesModule {
    @Provides
    @Singleton
    fun provideFakeHistory(): FakeHistoryCandles = FakeHistoryCandles()

    @Provides
    fun bindHistory(fake: FakeHistoryCandles): HistoryCandleSource = fake
}
