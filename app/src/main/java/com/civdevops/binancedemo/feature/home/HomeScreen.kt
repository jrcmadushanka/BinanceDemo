package com.civdevops.binancedemo.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.civdevops.binancedemo.core.designsystem.chart.Sparkline
import com.civdevops.binancedemo.core.designsystem.component.DescribedText
import com.civdevops.binancedemo.core.designsystem.component.DirectionIcon
import com.civdevops.binancedemo.core.designsystem.theme.LocalTradeColors
import com.civdevops.binancedemo.domain.money.isNegative
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.feature.security.DeviceRiskBanner
import com.civdevops.binancedemo.feature.security.DeviceRiskViewModel
import com.civdevops.binancedemo.ui.common.LocalMoneyFormatter
import com.civdevops.binancedemo.ui.common.TimeText

const val HOME_TOTAL_TAG = "home_total"
const val HOME_USD_TAG = "home_usd"
const val HOME_BTC_TAG = "home_btc"
const val HOME_PRICE_TAG = "home_price"
const val TRADE_ROW_TAG = "trade_row"
const val HOME_BUY_TAG = "home_buy"
const val HOME_SELL_TAG = "home_sell"

@Composable
fun HomeScreen(
    onTrade: (Side) -> Unit,
    onViewAll: () -> Unit,
    onTradeClick: (String) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
    riskViewModel: DeviceRiskViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val risk by riskViewModel.state.collectAsStateWithLifecycle()
    LazyColumn(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text(
                stringResource(R.string.home_greeting, state.profile?.displayName.orEmpty()),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        if (risk.bannerVisible) item { DeviceRiskBanner(onDismiss = riskViewModel::dismissBanner) }
        item { PortfolioCard(state) }
        item { MarketCard(state, onTrade) }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.recent_activity),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onViewAll) { Text(stringResource(R.string.view_all)) }
            }
        }
        if (state.recent.isEmpty() && !state.loading) {
            item { Text(stringResource(R.string.no_trades), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(state.recent, key = { it.id }) { trade -> TradeRow(trade, onClick = { onTradeClick(trade.id) }) }
    }
}

@Composable
private fun PortfolioCard(state: HomeUiState) {
    val formatter = LocalMoneyFormatter.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.portfolio_total), style = MaterialTheme.typography.labelLarge)
            val summary = state.summary
            if (summary == null) {
                Text(stringResource(R.string.loading))
                return@Column
            }
            val lastKnown = state.lastKnown
            if (!summary.priced && lastKnown != null) {
                // The price is not live: show the saved valuation, clearly marked (spec §6.4).
                Text(
                    formatter.usd(lastKnown.totalUsd),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag(HOME_TOTAL_TAG),
                )
                Text(
                    stringResource(R.string.last_known, TimeText.time(lastKnown.savedAt)),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text(
                    formatter.usd(summary.total),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.testTag(HOME_TOTAL_TAG),
                )
                val colors = LocalTradeColors.current
                Text(
                    stringResource(
                        R.string.portfolio_pnl,
                        formatter.signedUsd(summary.pnl),
                        formatter.percent(summary.pnlPercent),
                    ),
                    color = if (summary.pnl.isNegative) colors.sell else colors.buy,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            state.wallet?.let { wallet ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Balance(stringResource(R.string.wallet_usd), formatter.usd(wallet.usd), HOME_USD_TAG)
                    Balance(stringResource(R.string.wallet_btc), formatter.btc(wallet.btc), HOME_BTC_TAG)
                }
            }
        }
    }
}

@Composable
private fun Balance(label: String, value: String, tag: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag(tag))
    }
}

@Composable
private fun MarketCard(state: HomeUiState, onTrade: (Side) -> Unit) {
    val formatter = LocalMoneyFormatter.current
    val colors = LocalTradeColors.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.market_btc_usd), style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val price = state.price?.let(formatter::price) ?: stringResource(R.string.price_unavailable)
                val description = when (state.move) {
                    PriceMove.UP -> stringResource(R.string.price_description_up, price)
                    PriceMove.DOWN -> stringResource(R.string.price_description_down, price)
                    PriceMove.NONE -> stringResource(R.string.price_description, price)
                }
                DescribedText(
                    text = price,
                    description = description,
                    style = MaterialTheme.typography.headlineSmall,
                    color = when (state.move) {
                        PriceMove.UP -> colors.buy
                        PriceMove.DOWN -> colors.sell
                        PriceMove.NONE -> MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.testTag(HOME_PRICE_TAG),
                )
                if (state.move != PriceMove.NONE) DirectionIcon(up = state.move == PriceMove.UP, description = null)
            }
            state.ticker?.let { ticker ->
                Text(
                    "${stringResource(R.string.market_change_24h)} ${formatter.percent(ticker.changePercent)} · " +
                        "${stringResource(R.string.market_high_24h)} ${formatter.price(ticker.high)} · " +
                        "${stringResource(R.string.market_low_24h)} ${formatter.price(ticker.low)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Sparkline(state.sparkline, MaterialTheme.colorScheme.primary, Modifier.fillMaxWidth().height(40.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TradeButton(
                    stringResource(R.string.action_buy),
                    colors.buy,
                    Modifier.weight(1f).testTag(HOME_BUY_TAG),
                ) {
                    onTrade(Side.BUY)
                }
                TradeButton(
                    stringResource(R.string.action_sell),
                    colors.sell,
                    Modifier.weight(1f).testTag(HOME_SELL_TAG),
                ) {
                    onTrade(Side.SELL)
                }
            }
        }
    }
}

@Composable
fun TradeButton(
    label: String,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color),
    ) { Text(label) }
}

/** One ledger row: side (icon + text), quantity, price, total and time (spec §6.8). */
@Composable
fun TradeRow(trade: Trade, onClick: () -> Unit) {
    val formatter = LocalMoneyFormatter.current
    val buy = trade.side == Side.BUY
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .testTag(TRADE_ROW_TAG)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DirectionIcon(up = buy, description = null)
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(
                    R.string.trade_row,
                    stringResource(if (buy) R.string.action_buy else R.string.action_sell),
                    formatter.btc(trade.qty),
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                "${formatter.price(trade.price)} · ${TimeText.time(trade.executedAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(formatter.usd(trade.notional), style = MaterialTheme.typography.bodyLarge)
    }
}
