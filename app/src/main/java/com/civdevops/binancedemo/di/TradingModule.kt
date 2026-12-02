package com.civdevops.binancedemo.di

import com.civdevops.binancedemo.core.designsystem.format.MoneyFormatter
import com.civdevops.binancedemo.data.binance.MarketStartup
import com.civdevops.binancedemo.domain.auth.AccountAuth
import com.civdevops.binancedemo.domain.auth.AuthRepository
import com.civdevops.binancedemo.domain.config.ConfigRepository
import com.civdevops.binancedemo.domain.config.ConfigStartup
import com.civdevops.binancedemo.domain.integrity.IntegrityMonitor
import com.civdevops.binancedemo.domain.integrity.IntegritySealer
import com.civdevops.binancedemo.domain.integrity.LedgerReader
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.network.ConnectivityMonitor
import com.civdevops.binancedemo.domain.portfolio.ValuationRepository
import com.civdevops.binancedemo.domain.portfolio.ValuationSnapshotter
import com.civdevops.binancedemo.domain.profile.ProfileRepository
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.session.SessionStore
import com.civdevops.binancedemo.domain.startup.LocalStorage
import com.civdevops.binancedemo.domain.startup.StartupCoordinator
import com.civdevops.binancedemo.domain.startup.StartupProbe
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.IdGenerator
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.time.WallClock
import com.civdevops.binancedemo.domain.trading.MarketHaltTradingRules
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrder
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrderUseCase
import com.civdevops.binancedemo.domain.trading.TradeStore
import com.civdevops.binancedemo.domain.trading.TradingRules
import com.civdevops.binancedemo.domain.trading.TradingRulesProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.ZoneId
import java.util.Locale
import javax.inject.Singleton

/** The use cases are plain Kotlin classes from :domain, so we create them here. */
@Module
@InstallIn(SingletonComponent::class)
object TradingModule {

    /** Trading flag from config plus the market halt. The use case adds the integrity check per profile. */
    @Provides
    @Singleton
    fun provideTradingRules(market: MarketRepository, config: ConfigRepository): TradingRulesProvider =
        MarketHaltTradingRules(
            halted = { market.halted.value },
            base = { TradingRules(tradingEnabled = config.config.value.enableTrading) },
        )

    /** One per process, it keeps the lock state for each profile. */
    @Provides
    @Singleton
    fun provideIntegrityMonitor(reader: LedgerReader, sealer: IntegritySealer): IntegrityMonitor =
        IntegrityMonitor(reader, sealer)

    /** Singleton so everyone shares the same order mutex. */
    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun providePlaceMarketOrder(
        store: TradeStore,
        valuations: ValuationRepository,
        rules: TradingRulesProvider,
        serverClock: ServerClock,
        elapsedClock: ElapsedClock,
        sealer: IntegritySealer,
        integrity: IntegrityMonitor,
    ): PlaceMarketOrder =
        PlaceMarketOrderUseCase(store, valuations, rules, serverClock, elapsedClock, sealer, integrity)

    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun provideSessionManager(
        store: SessionStore,
        profiles: ProfileRepository,
        config: ConfigRepository,
        ids: IdGenerator,
        wallClock: WallClock,
        auth: AuthRepository,
    ): SessionManager = SessionManager(store, profiles, config, ids, wallClock, auth)

    @Provides
    @Singleton
    fun provideAccountAuth(auth: AuthRepository, session: SessionManager): AccountAuth = AccountAuth(auth, session)

    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun provideStartupCoordinator(
        session: SessionManager,
        config: ConfigRepository,
        connectivity: ConnectivityMonitor,
        market: MarketRepository,
        marketStartup: MarketStartup,
        probe: StartupProbe,
        configStartup: ConfigStartup,
        storage: LocalStorage,
    ): StartupCoordinator = StartupCoordinator(
        session = session,
        config = config,
        connectivity = connectivity,
        rateLimit = market.rateLimit,
        restoreMarket = { marketStartup.awaitStarted() },
        probe = probe,
        prepareConfig = configStartup::prepare,
        storage = storage,
    )

    @Provides
    @Singleton
    fun provideSnapshotter(
        valuations: ValuationRepository,
        elapsed: ElapsedClock,
        serverClock: ServerClock,
    ): ValuationSnapshotter = ValuationSnapshotter(valuations, elapsed, serverClock)

    /** Uses the device locale. */
    @Provides
    fun provideMoneyFormatter(): MoneyFormatter = MoneyFormatter(Locale.getDefault())

    /** Uses the device time zone for grouping by day. */
    @Provides
    fun provideZoneId(): ZoneId = ZoneId.systemDefault()
}
