package com.civdevops.binancedemo.di

import com.civdevops.binancedemo.core.testing.fakes.FakeAppForeground
import com.civdevops.binancedemo.core.testing.fakes.FakeConnectivityMonitor
import com.civdevops.binancedemo.core.testing.fakes.FakeMarketFeed
import com.civdevops.binancedemo.core.testing.fakes.FakeStartupProbe
import com.civdevops.binancedemo.core.testing.fakes.InMemoryUiSettings
import com.civdevops.binancedemo.data.di.DeviceStateModule
import com.civdevops.binancedemo.data.di.MarketRepositoryModule
import com.civdevops.binancedemo.data.di.SessionModule
import com.civdevops.binancedemo.data.di.StartupProbeModule
import com.civdevops.binancedemo.domain.config.ConfigRepository
import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.network.AppForeground
import com.civdevops.binancedemo.domain.network.ConnectivityMonitor
import com.civdevops.binancedemo.domain.session.SessionStore
import com.civdevops.binancedemo.domain.session.UiSettingsStore
import com.civdevops.binancedemo.domain.startup.StartupProbe
import com.civdevops.binancedemo.domain.testing.InMemorySessionStore
import com.civdevops.binancedemo.domain.time.ElapsedClock
import dagger.Module
import dagger.Provides
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import javax.inject.Singleton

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
}

@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [ConfigModule::class])
object TestConfigModule {
    @Provides
    @Singleton
    fun provideStaticConfig(): StaticConfigRepository = StaticConfigRepository()

    @Provides
    fun bindConfig(config: StaticConfigRepository): ConfigRepository = config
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
