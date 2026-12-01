package com.civdevops.binancedemo.feature.portfolio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.core.designsystem.theme.LocalTradeColors
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.money.isNegative
import com.civdevops.binancedemo.ui.common.LocalMoneyFormatter

const val PORTFOLIO_TOTAL_TAG = "portfolio_total"
const val PORTFOLIO_USD_TAG = "portfolio_usd"
const val PORTFOLIO_BTC_TAG = "portfolio_btc"
const val RESET_BUTTON_TAG = "reset_button"
const val RESET_FIELD_TAG = "reset_field"
const val RESET_CONFIRM_TAG = "reset_confirm"

@Composable
fun PortfolioScreen(viewModel: PortfolioViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val formatter = LocalMoneyFormatter.current
    val colors = LocalTradeColors.current
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val summary = state.summary
        val wallet = state.wallet
        if (summary == null || wallet == null) {
            Text(stringResource(R.string.loading))
            return@Column
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.portfolio_total), style = MaterialTheme.typography.labelLarge)
                Text(
                    formatter.usd(summary.total),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.testTag(PORTFOLIO_TOTAL_TAG),
                )
                Text(
                    stringResource(
                        R.string.portfolio_pnl,
                        formatter.signedUsd(summary.pnl),
                        formatter.percent(summary.pnlPercent),
                    ),
                    color = if (summary.pnl.isNegative) colors.sell else colors.buy,
                )
            }
        }
        PortfolioHistorySection()
        // Allocation bar: USD vs BTC by value (spec §6.7), with a text description for TalkBack.
        val usdShare = summary.usdShare.toFloat().coerceIn(0f, 1f)
        Text(stringResource(R.string.allocation), style = MaterialTheme.typography.titleMedium)
        val description = stringResource(
            R.string.allocation_description,
            formatter.percent(summary.usdShare * HUNDRED).removePrefix("+"),
            formatter.percent((ONE - summary.usdShare) * HUNDRED).removePrefix("+"),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .semantics { contentDescription = description },
        ) {
            if (usdShare >
                0f
            ) {
                Box(Modifier.weight(usdShare).fillMaxHeight().background(MaterialTheme.colorScheme.secondary))
            }
            if (usdShare <
                1f
            ) {
                Box(Modifier.weight(1f - usdShare).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Line(stringResource(R.string.wallet_usd), formatter.usd(wallet.usd), PORTFOLIO_USD_TAG)
                Line(stringResource(R.string.wallet_btc), formatter.btc(wallet.btc), PORTFOLIO_BTC_TAG)
                if (summary.priced) Line(stringResource(R.string.btc_value), formatter.usd(summary.btcValue), null)
                summary.averageEntry?.let { Line(stringResource(R.string.average_entry), formatter.price(it), null) }
            }
        }
        val dialog = state.resetDialog
        if (state.resetEnabled && dialog == null) {
            OutlinedButton(onClick = viewModel::openReset, modifier = Modifier.testTag(RESET_BUTTON_TAG)) {
                Text(stringResource(R.string.reset_portfolio))
            }
        }
        if (dialog != null) {
            ResetConfirmation(
                dialog = dialog,
                credit = state.initialUsd?.let(formatter::usd).orEmpty(),
                onTyped = viewModel::onResetTyped,
                onConfirm = viewModel::confirmReset,
                onDismiss = viewModel::dismissReset,
            )
        }
        if (state.resetDone) Text(stringResource(R.string.reset_done), color = MaterialTheme.colorScheme.primary)
    }
}

/** The typed confirmation for a reset (spec §6.7), shown in place rather than in a dialog window. */
@Composable
private fun ResetConfirmation(
    dialog: ResetDialog,
    credit: String,
    onTyped: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.reset_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.reset_body, credit, ResetDialog.RESET_WORD))
            OutlinedTextField(
                value = dialog.typed,
                onValueChange = onTyped,
                singleLine = true,
                label = { Text(stringResource(R.string.reset_field, ResetDialog.RESET_WORD)) },
                modifier = Modifier.fillMaxWidth().testTag(RESET_FIELD_TAG),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                TextButton(
                    onClick = onConfirm,
                    enabled = dialog.confirmed && !dialog.running,
                    modifier = Modifier.testTag(RESET_CONFIRM_TAG),
                ) { Text(stringResource(R.string.reset_confirm)) }
            }
        }
    }
}

@Composable
private fun Line(label: String, value: String, tag: String?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, modifier = if (tag != null) Modifier.testTag(tag) else Modifier)
    }
}

private val HUNDRED = decimal("100")
private val ONE = decimal("1")
