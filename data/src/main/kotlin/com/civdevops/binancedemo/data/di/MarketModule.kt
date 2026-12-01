package com.civdevops.binancedemo.data.di

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.lifecycle.ProcessLifecycleOwner
import com.civdevops.binancedemo.data.binance.BinanceGateway
import com.civdevops.binancedemo.data.binance.BinanceHosts
import com.civdevops.binancedemo.data.binance.BinanceRestApi
import com.civdevops.binancedemo.data.binance.BinanceStartupProbe
import com.civdevops.binancedemo.data.binance.HistoryCandleRepository
import com.civdevops.binancedemo.data.binance.KlinesFetcher
import com.civdevops.binancedemo.data.binance.MarketStartup
import com.civdevops.binancedemo.data.binance.MarketStreamManager
import com.civdevops.binancedemo.data.binance.okhttp.BinanceOkHttp
import com.civdevops.binancedemo.data.binance.okhttp.OkHttpBinanceTransports
import com.civdevops.binancedemo.data.binance.transport.HttpTransport
import com.civdevops.binancedemo.data.binance.transport.WebSocketTransport
import com.civdevops.binancedemo.data.platform.AndroidConnectivityMonitor
import com.civdevops.binancedemo.data.platform.LifecycleAppForeground
import com.civdevops.binancedemo.data.platform.TimeChangeObserver
import com.civdevops.binancedemo.domain.market.CandleCache
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.market.ratelimit.CooldownStore
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.network.AppForeground
import com.civdevops.binancedemo.domain.network.ConnectivityMonitor
import com.civdevops.binancedemo.domain.portfolio.HistoryCandleSource
import com.civdevops.binancedemo.domain.startup.StartupProbe
import com.civdevops.binancedemo.domain.time.BootCounter
import com.civdevops.binancedemo.domain.time.ClockStore
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.time.WallClock
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/** The network transports. Instrumented tests replace this module so they never reach Binance. */
@Module
@InstallIn(SingletonComponent::class)
object BinanceTransportModule {
    @Provides
    @Singleton
    fun provideTransports(@ApplicationContext context: Context): OkHttpBinanceTransports {
        val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        return OkHttpBinanceTransports(BinanceOkHttp.create(debug = debuggable))
    }

    @Provides
    fun provideHttpTransport(transports: OkHttpBinanceTransports): HttpTransport = transports.http

    @Provides
    fun provideWebSocketTransport(transports: OkHttpBinanceTransports): WebSocketTransport = transports.sockets
}

@Module
@InstallIn(SingletonComponent::class)
object MarketModule {

    @Provides
    @Singleton
    fun provideServerClock(wall: WallClock, elapsed: ElapsedClock): ServerClock = ServerClock(wall, elapsed)

    @Provides
    @Singleton
    fun provideHosts(): BinanceHosts = BinanceHosts()

    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun provideGateway(
        @ApplicationScope scope: CoroutineScope,
        http: HttpTransport,
        hosts: BinanceHosts,
        connectivity: ConnectivityMonitor,
        cooldownStore: CooldownStore,
        bootCounter: BootCounter,
        elapsed: ElapsedClock,
        wall: WallClock,
        serverClock: ServerClock,
    ): BinanceGateway =
        BinanceGateway(scope, http, hosts, connectivity, cooldownStore, bootCounter, elapsed, wall, serverClock)

    @Provides
    @Singleton
    fun provideRestApi(
        gateway: BinanceGateway,
        serverClock: ServerClock,
        elapsed: ElapsedClock,
        clockStore: ClockStore,
        bootCounter: BootCounter,
    ): BinanceRestApi = BinanceRestApi(gateway, serverClock, elapsed, clockStore, bootCounter)

    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun provideStreamManager(
        @ApplicationScope scope: CoroutineScope,
        @DefaultDispatcher dispatcher: CoroutineDispatcher,
        gateway: BinanceGateway,
        rest: BinanceRestApi,
        sockets: WebSocketTransport,
        connectivity: ConnectivityMonitor,
        foreground: AppForeground,
        candleCache: CandleCache,
        elapsed: ElapsedClock,
        serverClock: ServerClock,
    ): MarketStreamManager = MarketStreamManager(
        scope, dispatcher, gateway, rest, sockets, connectivity, foreground, candleCache, elapsed, serverClock,
    )

    @Provides
    @Singleton
    fun provideMarketStartup(
        @ApplicationScope scope: CoroutineScope,
        gateway: BinanceGateway,
        rest: BinanceRestApi,
        stream: MarketStreamManager,
    ): MarketStartup = MarketStartup(scope, gateway, rest, stream)

    @Provides
    fun provideTimeChangeObserver(@ApplicationContext context: Context): TimeChangeObserver =
        TimeChangeObserver(context)
}

/** Portfolio history klines (spec §6.13). UI tests replace it with a scripted source. */
@Module
@InstallIn(SingletonComponent::class)
object HistoryCandlesModule {
    /** Via the gateway; cache only while rate limited or blocked. */
    @Provides
    @Singleton
    fun provideHistoryCandles(gateway: BinanceGateway, rest: BinanceRestApi, cache: CandleCache): HistoryCandleSource =
        HistoryCandleRepository(
            fetcher = KlinesFetcher { interval, limit, startTime -> rest.klines(interval, limit, startTime) },
            cache = cache,
            paused = { gateway.rateLimit.value != RateLimitState.Open || gateway.restriction.value != null },
        )
}

/** The splash probe. UI tests replace it to script each result (spec §11.3 U1). */
@Module
@InstallIn(SingletonComponent::class)
object StartupProbeModule {
    @Provides
    fun provideStartupProbe(rest: BinanceRestApi): StartupProbe = BinanceStartupProbe(rest)
}

/** Connectivity and app foreground. UI tests replace this module with fakes (spec §11.3). */
@Module
@InstallIn(SingletonComponent::class)
object DeviceStateModule {
    @Provides
    @Singleton
    fun provideConnectivity(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
    ): ConnectivityMonitor = AndroidConnectivityMonitor(context, scope)

    @Provides
    @Singleton
    fun provideAppForeground(@ApplicationScope scope: CoroutineScope): AppForeground =
        LifecycleAppForeground(ProcessLifecycleOwner.get().lifecycle, scope)
}

/** The market source screens read. UI tests replace it with a fake feed (spec §11.3). */
@Module
@InstallIn(SingletonComponent::class)
object MarketRepositoryModule {
    /** One stream manager per process: the repository is the same instance (spec §3 #9). */
    @Provides
    fun provideMarketRepository(manager: MarketStreamManager): MarketRepository = manager
}
