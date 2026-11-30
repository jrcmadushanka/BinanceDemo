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

/** Trades of one day, newest first (sticky date headers, spec §6.8). */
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
 * The ledger, newest first (spec §6.8). The domain port is a Flow of the profile's trades; the list
 * is grouped by day in the device time zone. Paging 3 is not used: see PROGRESS (deviation).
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

    /** Trades are grouped by the server-time day they executed, in the device time zone. */
    private fun day(trade: Trade): LocalDate = Instant.ofEpochMilli(trade.executedAt).atZone(zone).toLocalDate()

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

/** Buy or sell label key, used by the row and the details. */
val Trade.isBuy: Boolean get() = side == Side.BUY
