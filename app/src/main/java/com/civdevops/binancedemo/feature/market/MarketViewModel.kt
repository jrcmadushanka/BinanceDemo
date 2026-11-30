package com.civdevops.binancedemo.feature.market

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.ConnectionStatus
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.market.Ticker24h
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.ui.common.ConnectionStatusSource
import com.civdevops.binancedemo.ui.common.sampledQuote
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** The chart's states (spec §6.5). */
sealed interface ChartState {
    data object Loading : ChartState

    data class Data(val candles: List<Candle>, val cached: Boolean) : ChartState

    /** No candles and no way to load them now; Retry is offered. */
    data object Error : ChartState
}

data class MarketUiState(
    val price: Price? = null,
    val ticker: Ticker24h? = null,
    val status: ConnectionStatus = ConnectionStatus.Connecting,
    val chart: ChartState = ChartState.Loading,
)

@HiltViewModel
class MarketViewModel @Inject constructor(private val market: MarketRepository, statusSource: ConnectionStatusSource) :
    ViewModel() {

    val state: StateFlow<MarketUiState> = combine(
        market.sampledQuote(),
        market.ticker,
        market.candles,
        statusSource.status,
    ) { quote, ticker, candles, status ->
        MarketUiState(
            price = quote?.price,
            ticker = ticker,
            status = status,
            chart = chartState(candles, status),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), MarketUiState())

    /** Error state's Retry: reconnect and reload history now; the gateway still applies any cooldown. */
    fun retry() = market.retry()

    private fun chartState(candles: List<Candle>, status: ConnectionStatus): ChartState = when {
        candles.isNotEmpty() -> ChartState.Data(candles, cached = !status.isLive)

        status == ConnectionStatus.Connecting || status.isLive || status is ConnectionStatus.Reconnecting ->
            ChartState.Loading

        else -> ChartState.Error
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
