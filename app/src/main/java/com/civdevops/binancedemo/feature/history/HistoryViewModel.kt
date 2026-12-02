package com.civdevops.binancedemo.feature.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.trading.PortfolioRepository
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.ui.common.trades
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

enum class HistoryFilter { ALL, BUY, SELL }

/** Trades for one day, newest first. */
data class TradeDay(val date: LocalDate, val trades: List<Trade>)

data class HistoryUiState(
    val loading: Boolean = true,
    val filter: HistoryFilter = HistoryFilter.ALL,
    val days: List<TradeDay> = emptyList(),
    val selected: Trade? = null,
) {
    val empty: Boolean get() = !loading && days.isEmpty()
}

/**
 * Trade history, newest first, grouped by day in the device time zone. The list is small enough
 * that we just use the Flow and don't need Paging.
 */
@HiltViewModel
class HistoryViewModel @Inject constructor(
    session: SessionManager,
    portfolio: PortfolioRepository,
    private val zone: ZoneId,
) : ViewModel() {

    private val filter = MutableStateFlow(HistoryFilter.ALL)
    private val selectedId = MutableStateFlow<String?>(null)

    val state: StateFlow<HistoryUiState> = combine(
        session.trades(portfolio),
        filter,
        selectedId,
    ) { trades, filter, selectedId ->
        val shown = trades.filter { filter == HistoryFilter.ALL || it.side.name == filter.name }
        HistoryUiState(
            loading = false,
            filter = filter,
            days = shown.groupBy { day(it) }.map { (date, dayTrades) -> TradeDay(date, dayTrades) },
            selected = trades.firstOrNull { it.id == selectedId },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), HistoryUiState())

    fun setFilter(value: HistoryFilter) {
        filter.value = value
    }

    fun selectId(tradeId: String?) {
        selectedId.value = tradeId
    }

    /** Grouped by the day the trade executed (server time) in the device time zone. */
    private fun day(trade: Trade): LocalDate = Instant.ofEpochMilli(trade.executedAt).atZone(zone).toLocalDate()

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

val Trade.isBuy: Boolean get() = side == Side.BUY
