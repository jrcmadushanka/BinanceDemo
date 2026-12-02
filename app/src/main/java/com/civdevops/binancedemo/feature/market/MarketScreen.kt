package com.civdevops.binancedemo.feature.market

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.core.designsystem.chart.CandlestickChart
import com.civdevops.binancedemo.core.designsystem.component.DescribedText
import com.civdevops.binancedemo.core.designsystem.theme.LocalTradeColors
import com.civdevops.binancedemo.domain.market.ConnectionStatus
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Scales
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.money.floorTo
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.feature.home.TradeButton
import com.civdevops.binancedemo.ui.common.LocalMoneyFormatter
import com.civdevops.binancedemo.ui.common.TimeText

const val MARKET_PRICE_TAG = "market_price"
const val CHART_RETRY_TAG = "chart_retry"

@Composable
fun MarketScreen(onTrade: (Side) -> Unit, viewModel: MarketViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val formatter = LocalMoneyFormatter.current
    val colors = LocalTradeColors.current
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val price = state.price?.let(formatter::price) ?: stringResource(R.string.price_unavailable)
        DescribedText(
            text = price,
            description = stringResource(R.string.price_description, price),
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.testTag(MARKET_PRICE_TAG),
        )
        state.ticker?.let { ticker ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Stat(stringResource(R.string.market_change_24h), formatter.percent(ticker.changePercent))
                Stat(stringResource(R.string.market_high_24h), formatter.price(ticker.high))
                Stat(stringResource(R.string.market_low_24h), formatter.price(ticker.low))
            }
        }
        // Retry is disabled while paused, the cooldown has to run out first.
        Chart(state.chart, retryEnabled = state.status !is ConnectionStatus.Paused, onRetry = viewModel::retry)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TradeButton(stringResource(R.string.action_buy), colors.buy, Modifier.weight(1f)) { onTrade(Side.BUY) }
            TradeButton(stringResource(R.string.action_sell), colors.sell, Modifier.weight(1f)) { onTrade(Side.SELL) }
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Chart(chart: ChartState, retryEnabled: Boolean, onRetry: () -> Unit) {
    val formatter = LocalMoneyFormatter.current
    when (chart) {
        ChartState.Loading -> Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Text(stringResource(R.string.chart_loading))
            }
        }

        ChartState.Error -> Column(
            Modifier.fillMaxWidth().height(260.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.chart_error))
            OutlinedButton(onClick = onRetry, enabled = retryEnabled, modifier = Modifier.testTag(CHART_RETRY_TAG)) {
                Text(stringResource(R.string.action_retry))
            }
        }

        is ChartState.Data -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CandlestickChart(
                candles = chart.candles,
                // Only for axis labels. The grid value is just a drawing coordinate, we floor it to
                // the cent to show it.
                priceLabel = { formatter.price(Price.of(decimal(it.toString()).floorTo(Scales.PRICE))) },
                timeLabel = { TimeText.axis(it) },
                contentDescription = stringResource(R.string.chart_description, chart.candles.size),
            )
            if (chart.cached) {
                Text(
                    stringResource(R.string.chart_cached),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
