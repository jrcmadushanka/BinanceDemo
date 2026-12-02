package com.civdevops.binancedemo.feature.portfolio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.domain.config.ConfigRepository
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.portfolio.HistoryCandleSource
import com.civdevops.binancedemo.domain.portfolio.HistoryCandles
import com.civdevops.binancedemo.domain.portfolio.HistoryChange
import com.civdevops.binancedemo.domain.portfolio.HistoryRange
import com.civdevops.binancedemo.domain.portfolio.PortfolioHistoryCalculator
import com.civdevops.binancedemo.domain.portfolio.ValuePoint
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.trading.PortfolioRepository
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.ui.common.ConnectionStatusSource
import com.civdevops.binancedemo.ui.common.sampledQuote
import com.civdevops.binancedemo.ui.common.trades
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest

/** State for the portfolio value chart. */
data class PortfolioHistoryUiState(
    val enabled: Boolean = true,
    val range: HistoryRange = HistoryRange.DAY,
    val loading: Boolean = true,
    val points: List<ValuePoint> = emptyList(),
    val change: HistoryChange? = null,
    /** Rate limited or offline, so it's drawn from the cache with "Updated [updatedAt]". */
    val cachedOnly: Boolean = false,
    val updatedAt: Long? = null,
    /** Nothing in the cache and nothing fetched, so show the empty state with Retry. */
    val empty: Boolean = false,
    /** Index of the point being scrubbed, or null. */
    val selected: Int? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
@Suppress("LongParameterList") // needs all of these for the screen state
class PortfolioHistoryViewModel @Inject constructor(
    session: SessionManager,
    portfolio: PortfolioRepository,
    market: MarketRepository,
    config: ConfigRepository,
    statusSource: ConnectionStatusSource,
    private val candles: HistoryCandleSource,
    private val clock: ServerClock,
) : ViewModel() {

    private data class Request(val profile: Profile, val trades: List<Trade>, val range: HistoryRange)

    private sealed interface Load {
        data object Disabled : Load

        data class Loading(val range: HistoryRange) : Load

        data class Done(val request: Request, val start: Long, val result: HistoryCandles) : Load
    }

    private val range = MutableStateFlow(HistoryRange.DAY)
    private val retries = MutableStateFlow(0)
    private val selected = MutableStateFlow<Int?>(null)

    private val enabled = config.config.map { it.enablePortfolioHistoryChart }.distinctUntilChanged()

    /**
     * Reload candles when the range changes, a new trade comes in, the user hits retry, or the
     * market goes live again.
     */
    private val load: Flow<Load> = combine(
        enabled,
        session.activeProfile,
        session.trades(portfolio),
        range,
        combine(retries, statusSource.status.map { it.isLive }.distinctUntilChanged()) { r, live -> r to live },
    ) { on, profile, trades, range, _ ->
        if (on && profile != null) Request(profile, trades, range) else null
    }.transformLatest { request ->
        if (request == null) {
            emit(Load.Disabled)
            return@transformLatest
        }
        emit(Load.Loading(request.range))
        val now = clock.nowMillis()
        val start = PortfolioHistoryCalculator.rangeStart(request.range, request.profile.createdAt, now)
        emit(Load.Done(request, start, candles.load(request.range, start, now)))
    }

    val state: StateFlow<PortfolioHistoryUiState> = combine(
        load,
        market.sampledQuote(),
        statusSource.status,
        selected,
    ) { load, quote, status, selected ->
        when (load) {
            Load.Disabled -> PortfolioHistoryUiState(enabled = false, loading = false)

            is Load.Loading -> PortfolioHistoryUiState(range = load.range, loading = true)

            is Load.Done -> {
                val live = quote?.price.takeIf { status.isLive }
                val result = load.result
                val points = if (result.candles.isEmpty()) {
                    emptyList()
                } else {
                    PortfolioHistoryCalculator.points(
                        seedUsd = load.request.profile.initialUsd,
                        trades = load.request.trades,
                        candles = result.candles,
                        start = load.start,
                        now = clock.nowMillis(),
                        live = live,
                    )
                }
                PortfolioHistoryUiState(
                    range = load.request.range,
                    loading = false,
                    points = points,
                    change = PortfolioHistoryCalculator.change(points),
                    cachedOnly = result.cachedOnly,
                    updatedAt = result.updatedAt,
                    empty = points.isEmpty(),
                    selected = selected?.takeIf { it in points.indices },
                )
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), PortfolioHistoryUiState())

    fun selectRange(value: HistoryRange) {
        selected.value = null
        range.value = value
    }

    fun retry() {
        retries.value++
    }

    fun scrub(index: Int?) {
        selected.value = index
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
