package com.civdevops.binancedemo.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.domain.market.ConnectionStatus
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.market.Ticker24h
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.portfolio.PortfolioMath
import com.civdevops.binancedemo.domain.portfolio.PortfolioSummary
import com.civdevops.binancedemo.domain.portfolio.ValuationRepository
import com.civdevops.binancedemo.domain.portfolio.ValuationSnapshot
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.trading.PortfolioRepository
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet
import com.civdevops.binancedemo.ui.common.ConnectionStatusSource
import com.civdevops.binancedemo.ui.common.sampledQuote
import com.civdevops.binancedemo.ui.common.trades
import com.civdevops.binancedemo.ui.common.wallet
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn

/** Which way the price last moved, for the up/down flash (spec §6.4). */
enum class PriceMove { UP, DOWN, NONE }

data class HomeUiState(
    val loading: Boolean = true,
    val profile: Profile? = null,
    val status: ConnectionStatus = ConnectionStatus.Connecting,
    val wallet: Wallet? = null,
    val summary: PortfolioSummary? = null,
    /** The saved valuation, shown as "Last known" when the price is not live. */
    val lastKnown: ValuationSnapshot? = null,
    val price: Price? = null,
    val move: PriceMove = PriceMove.NONE,
    val ticker: Ticker24h? = null,
    val sparkline: List<Double> = emptyList(),
    val recent: List<Trade> = emptyList(),
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    session: SessionManager,
    portfolio: PortfolioRepository,
    valuations: ValuationRepository,
    market: MarketRepository,
    statusSource: ConnectionStatusSource,
) : ViewModel() {

    private data class Priced(val price: Price?, val move: PriceMove)

    private val priced = market.sampledQuote()
        .map { it?.price }
        .scan(Priced(null, PriceMove.NONE)) { previous, price ->
            val move = when {
                price == null || previous.price == null -> PriceMove.NONE
                price > previous.price -> PriceMove.UP
                price < previous.price -> PriceMove.DOWN
                else -> previous.move
            }
            Priced(price, move)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val lastKnown = session.activeProfile.flatMapLatest { profile ->
        if (profile == null) flowOf(null) else valuations.observe(profile.id)
    }

    private val account = combine(
        session.activeProfile,
        session.wallet(portfolio),
        session.trades(portfolio),
        lastKnown,
    ) { profile, wallet, trades, snapshot -> Account(profile, wallet, trades, snapshot) }

    private data class Account(
        val profile: Profile?,
        val wallet: Wallet?,
        val trades: List<Trade>,
        val lastKnown: ValuationSnapshot?,
    )

    val state: StateFlow<HomeUiState> = combine(
        account,
        priced,
        market.ticker,
        market.candles,
        statusSource.status,
    ) { account, priced, ticker, candles, status ->
        val live = status.isLive
        val price = priced.price.takeIf { live }
        HomeUiState(
            loading = account.profile == null || account.wallet == null,
            profile = account.profile,
            status = status,
            wallet = account.wallet,
            summary = account.wallet?.let { wallet ->
                PortfolioMath.summary(wallet, price, account.profile?.initialUsd ?: wallet.usd, account.trades)
            },
            lastKnown = account.lastKnown.takeIf { !live },
            price = priced.price,
            move = priced.move,
            ticker = ticker,
            sparkline = candles.takeLast(SPARKLINE_POINTS).map { it.close.value.toDouble() },
            recent = account.trades.take(RECENT_TRADES),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), HomeUiState())

    private companion object {
        const val RECENT_TRADES = 5
        const val SPARKLINE_POINTS = 60
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
