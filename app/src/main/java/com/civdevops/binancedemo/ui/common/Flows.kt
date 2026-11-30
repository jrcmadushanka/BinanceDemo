package com.civdevops.binancedemo.ui.common

import com.civdevops.binancedemo.domain.market.MARKET_UI_UPDATE_INTERVAL_MS
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.trading.PortfolioRepository
import com.civdevops.binancedemo.domain.trading.Quote
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transform

/**
 * The quote at the UI rate (spec §4.3): at most one update per [MARKET_UI_UPDATE_INTERVAL_MS], always
 * the latest. The engine reads the live value at Confirm; screens only see this throttled copy. Unlike
 * `sample`, nothing is scheduled while no new quote arrives.
 */
// StateFlow is already conflated: while the wait runs, only the latest quote is kept.
fun MarketRepository.sampledQuote(): Flow<Quote?> = quote.transform {
    emit(it)
    delay(MARKET_UI_UPDATE_INTERVAL_MS)
}

/** The signed-in profile's wallet, or null when signed out (spec §6.2 isolation). */
@OptIn(ExperimentalCoroutinesApi::class)
fun SessionManager.wallet(portfolio: PortfolioRepository): Flow<Wallet?> =
    activeProfile.flatMapLatest { profile: Profile? ->
        if (profile == null) flowOf(null) else portfolio.observeWallet(profile.id)
    }

/** The signed-in profile's trades, newest first. */
@OptIn(ExperimentalCoroutinesApi::class)
fun SessionManager.trades(portfolio: PortfolioRepository): Flow<List<Trade>> =
    activeProfile.flatMapLatest { profile: Profile? ->
        if (profile == null) flowOf(emptyList()) else portfolio.observeTrades(profile.id)
    }
