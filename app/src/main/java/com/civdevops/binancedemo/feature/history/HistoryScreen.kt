package com.civdevops.binancedemo.feature.history

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.feature.home.TradeRow
import com.civdevops.binancedemo.ui.common.LocalMoneyFormatter
import com.civdevops.binancedemo.ui.common.TimeText
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

const val HISTORY_EMPTY_TAG = "history_empty"

/** The ledger, newest first, with sticky date headers and an All/Buy/Sell filter (spec §6.8). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryScreen(onTradeClick: (String) -> Unit, viewModel: HistoryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    Column {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryFilter.entries.forEach { filter ->
                FilterChip(
                    selected = state.filter == filter,
                    onClick = { viewModel.setFilter(filter) },
                    label = {
                        Text(
                            stringResource(
                                when (filter) {
                                    HistoryFilter.ALL -> R.string.filter_all
                                    HistoryFilter.BUY -> R.string.filter_buy
                                    HistoryFilter.SELL -> R.string.filter_sell
                                },
                            ),
                        )
                    },
                )
            }
        }
        if (state.empty) {
            Text(
                stringResource(R.string.no_trades),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp).testTag(HISTORY_EMPTY_TAG),
            )
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp)) {
            state.days.forEach { day ->
                stickyHeader(key = day.date.toString()) {
                    Text(
                        dateFormat.format(day.date),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.background)
                            .padding(vertical = 8.dp),
                    )
                }
                items(day.trades, key = { it.id }) { trade -> TradeRow(trade, onClick = { onTradeClick(trade.id) }) }
            }
        }
    }
}

/** The full receipt of one trade (spec §6.8). Integrity status arrives with sealing in Phase 6. */
@Composable
fun TradeDetailScreen(tradeId: String, viewModel: HistoryViewModel = hiltViewModel()) {
    LaunchedEffect(tradeId) { viewModel.selectId(tradeId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val trade = state.selected ?: return
    val formatter = LocalMoneyFormatter.current
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.trade_details), style = MaterialTheme.typography.titleLarge)
        Detail(
            stringResource(R.string.trade_review_side),
            stringResource(if (trade.isBuy) R.string.action_buy else R.string.action_sell),
        )
        Detail(stringResource(R.string.trade_receipt_price), formatter.price(trade.price))
        Detail(stringResource(R.string.trade_receipt_qty), formatter.btc(trade.qty))
        Detail(stringResource(R.string.trade_receipt_total), formatter.usd(trade.notional))
        Detail(stringResource(R.string.trade_receipt_usd_after), formatter.usd(trade.usdAfter))
        Detail(stringResource(R.string.trade_receipt_btc_after), formatter.btc(trade.btcAfter))
        Detail(stringResource(R.string.trade_detail_time), TimeText.dateTime(trade.executedAt))
        Detail(
            stringResource(R.string.trade_detail_clock),
            stringResource(if (trade.clockSynced) R.string.clock_synced else R.string.clock_device),
        )
        Detail(stringResource(R.string.trade_detail_sequence), trade.sequence.toString())
        Detail(stringResource(R.string.trade_detail_agg), trade.aggTradeId.toString())
        Detail(stringResource(R.string.trade_receipt_id), trade.id)
        val seal = trade.mac?.let { stringResource(R.string.trade_detail_integrity_sealed, it.take(MAC_PREVIEW_CHARS)) }
        Detail(
            stringResource(R.string.trade_detail_integrity),
            seal ?: stringResource(R.string.trade_detail_integrity_unsealed),
        )
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

/** How much of the trade MAC the detail screen shows (spec §9.4); the full value adds nothing for a user. */
private const val MAC_PREVIEW_CHARS = 12
