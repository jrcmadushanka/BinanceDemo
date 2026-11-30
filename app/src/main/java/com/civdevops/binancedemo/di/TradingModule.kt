package com.civdevops.binancedemo.di

import com.civdevops.binancedemo.domain.portfolio.ValuationRepository
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.time.WallClock
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrder
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrderUseCase
import com.civdevops.binancedemo.domain.trading.StaticTradingRules
import com.civdevops.binancedemo.domain.trading.TradeStore
import com.civdevops.binancedemo.domain.trading.TradingRulesProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Use cases are plain domain classes wired here (spec §4.4 rule 9). */
@Module
@InstallIn(SingletonComponent::class)
object TradingModule {

    @Provides
    @Singleton
    fun provideServerClock(wall: WallClock, elapsed: ElapsedClock): ServerClock = ServerClock(wall, elapsed)

    /**
     * Phase 2 default. The config flag (Phase 5), the market halt (Phase 3) and the integrity state
     * (Phase 6) replace it; the use case already enforces every rule it returns.
     */
    @Provides
    @Singleton
    fun provideTradingRules(): TradingRulesProvider = StaticTradingRules()

    /** A singleton, so every caller shares the order mutex (spec §4.3). */
    @Provides
    @Singleton
    fun providePlaceMarketOrder(
        store: TradeStore,
        valuations: ValuationRepository,
        rules: TradingRulesProvider,
        serverClock: ServerClock,
        elapsedClock: ElapsedClock,
    ): PlaceMarketOrder = PlaceMarketOrderUseCase(store, valuations, rules, serverClock, elapsedClock)
}
