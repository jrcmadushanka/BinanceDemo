package com.civdevops.binancedemo.feature.portfolio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.core.designsystem.R as DsR
import com.civdevops.binancedemo.core.designsystem.chart.LineChart
import com.civdevops.binancedemo.core.designsystem.chart.LinePoint
import com.civdevops.binancedemo.core.designsystem.theme.LocalTradeColors
import com.civdevops.binancedemo.domain.portfolio.HistoryRange
import com.civdevops.binancedemo.ui.common.LocalMoneyFormatter
import com.civdevops.binancedemo.ui.common.TimeText

const val HISTORY_CHANGE_TAG = "history_change"
const val HISTORY_CHART_EMPTY_TAG = "history_chart_empty"
const val HISTORY_RETRY_TAG = "history_retry"

/** Test tag for each range chip, e.g. `history_range_WEEK`. */
fun historyRangeTag(range: HistoryRange) = "history_range_${range.name}"

/** Portfolio value chart shown above the wallets. Hidden when the flag is off. */
@Composable
fun PortfolioHistorySection(viewModel: PortfolioHistoryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (!state.enabled) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.history_title), style = MaterialTheme.typography.titleMedium)
            HistoryHeader(state)
            when {
                state.loading && state.points.isEmpty() -> Text(stringResource(R.string.loading))

                state.empty -> Row(
                    Modifier.fillMaxWidth().testTag(HISTORY_CHART_EMPTY_TAG),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(R.string.history_empty), Modifier.weight(1f))
                    TextButton(onClick = viewModel::retry, modifier = Modifier.testTag(HISTORY_RETRY_TAG)) {
                        Text(stringResource(R.string.action_retry))
                    }
                }

                else -> HistoryChart(state, viewModel::scrub)
            }
            RangeChips(state.range, viewModel::selectRange)
        }
    }
}

@Composable
private fun HistoryHeader(state: PortfolioHistoryUiState) {
    val formatter = LocalMoneyFormatter.current
    val colors = LocalTradeColors.current
    val scrubbed = state.selected?.let(state.points::getOrNull)
    if (scrubbed != null) {
        Text(
            stringResource(R.string.history_point, formatter.usd(scrubbed.value), TimeText.dateTime(scrubbed.time)),
            style = MaterialTheme.typography.bodyLarge,
        )
        return
    }
    val change = state.change ?: return
    val color = if (change.isUp) colors.buy else colors.sell
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        // Arrow and sign show the direction too, so it doesn't rely only on colour.
        Icon(
            painterResource(if (change.isUp) DsR.drawable.ic_arrow_up else DsR.drawable.ic_arrow_down),
            contentDescription = stringResource(
                if (change.isUp) R.string.history_change_up else R.string.history_change_down,
            ),
            tint = color,
            modifier = Modifier.size(16.dp),
        )
        Text(
            stringResource(
                R.string.history_change,
                formatter.signedUsd(change.amount),
                change.percent?.let(formatter::percent).orEmpty(),
            ),
            color = color,
            modifier = Modifier.testTag(HISTORY_CHANGE_TAG),
        )
    }
    if (state.cachedOnly) {
        state.updatedAt?.let {
            Text(
                stringResource(R.string.history_updated, TimeText.time(it)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HistoryChart(state: PortfolioHistoryUiState, onScrub: (Int?) -> Unit) {
    val formatter = LocalMoneyFormatter.current
    val colors = LocalTradeColors.current
    val points = remember(state.points) { state.points.map { LinePoint(it.time, it.value.value.toDouble()) } }
    val change = state.change
    val percent = change?.percent
    val rangeName = stringResource(longName(state.range))
    val summary = when {
        percent == null -> stringResource(R.string.history_summary_flat, rangeName)
        change.isUp -> stringResource(R.string.history_summary_up, formatter.percent(percent), rangeName)
        else -> stringResource(R.string.history_summary_down, formatter.percent(percent.abs()), rangeName)
    }
    LineChart(
        points = points,
        color = if (change?.isUp != false) colors.buy else colors.sell,
        contentDescription = summary.replace("+", ""),
        selected = state.selected,
        onScrub = onScrub,
    )
}

@Composable
private fun RangeChips(selected: HistoryRange, onSelect: (HistoryRange) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HistoryRange.entries.forEach { range ->
            FilterChip(
                selected = range == selected,
                onClick = { onSelect(range) },
                modifier = Modifier.testTag(historyRangeTag(range)),
                label = { Text(stringResource(shortName(range))) },
            )
        }
    }
}

private fun shortName(range: HistoryRange) = when (range) {
    HistoryRange.DAY -> R.string.history_range_day
    HistoryRange.WEEK -> R.string.history_range_week
    HistoryRange.MONTH -> R.string.history_range_month
    HistoryRange.ALL -> R.string.history_range_all
}

private fun longName(range: HistoryRange) = when (range) {
    HistoryRange.DAY -> R.string.history_range_day_long
    HistoryRange.WEEK -> R.string.history_range_week_long
    HistoryRange.MONTH -> R.string.history_range_month_long
    HistoryRange.ALL -> R.string.history_range_all_long
}
