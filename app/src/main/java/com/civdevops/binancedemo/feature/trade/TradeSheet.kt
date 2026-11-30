package com.civdevops.binancedemo.feature.trade

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.core.designsystem.theme.LocalTradeColors
import com.civdevops.binancedemo.domain.money.AmountInput
import com.civdevops.binancedemo.domain.money.AmountParse
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.TradePreview
import com.civdevops.binancedemo.ui.common.LocalMoneyFormatter
import com.civdevops.binancedemo.ui.common.orderErrorMessage

const val TRADE_SHEET_TAG = "trade_sheet"
const val TRADE_INPUT_TAG = "trade_input"
const val TRADE_MAX_TAG = "trade_max"
const val TRADE_REVIEW_TAG = "trade_review"
const val TRADE_CONFIRM_TAG = "trade_confirm"
const val TRADE_DONE_TAG = "trade_done"
const val TRADE_MESSAGE_TAG = "trade_message"
const val TRADE_RECEIPT_TAG = "trade_receipt"

/** The trade bottom sheet (spec §6.6): Edit → Review → Confirm → receipt. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TradeSheet(viewModel: TradeViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (!state.open) return
    ModalBottomSheet(onDismissRequest = viewModel::close, modifier = Modifier.testTag(TRADE_SHEET_TAG)) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state.step) {
                TradeStep.EDIT -> EditStep(state, viewModel)
                TradeStep.REVIEW -> ReviewStep(state, viewModel)
                TradeStep.DONE -> ReceiptStep(state, viewModel::close)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditStep(state: TradeUiState, viewModel: TradeViewModel) {
    val formatter = LocalMoneyFormatter.current
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Side.entries.forEachIndexed { index, side ->
            SegmentedButton(
                selected = state.side == side,
                onClick = { viewModel.selectSide(side) },
                shape = SegmentedButtonDefaults.itemShape(index, Side.entries.size),
            ) { Text(stringResource(if (side == Side.BUY) R.string.action_buy else R.string.action_sell)) }
        }
    }
    val wallet = state.wallet
    val available = when {
        wallet == null -> ""
        state.side == Side.BUY -> formatter.usd(wallet.usd)
        else -> formatter.btc(wallet.btc)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.trade_available, available), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = viewModel::max, modifier = Modifier.testTag(TRADE_MAX_TAG)) {
            Text(stringResource(R.string.trade_max))
        }
    }
    OutlinedTextField(
        value = state.input,
        onValueChange = viewModel::onInput,
        label = {
            Text(
                stringResource(
                    if (state.side ==
                        Side.BUY
                    ) {
                        R.string.trade_amount_usd
                    } else {
                        R.string.trade_amount_btc
                    },
                ),
            )
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth().testTag(TRADE_INPUT_TAG),
    )
    PreviewLine(state)
    Button(
        onClick = viewModel::review,
        enabled = state.canReview,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(TRADE_REVIEW_TAG),
    ) { Text(stringResource(R.string.trade_review)) }
}

/** The live estimate, or why the order can't go ahead (spec §6.6). */
@Composable
private fun PreviewLine(state: TradeUiState) {
    val formatter = LocalMoneyFormatter.current
    val (text, isError) = when (val preview = state.preview) {
        TradePreview.Empty -> "" to false

        is TradePreview.Blocked -> orderErrorMessage(preview.reason) to true

        is TradePreview.Invalid -> orderErrorMessage(preview.reason) to true

        is TradePreview.Estimate -> {
            val fill = preview.fill
            val amount = if (state.side == Side.BUY) formatter.btc(fill.qty) else formatter.usd(fill.notional)
            stringResource(R.string.trade_estimate_buy, amount, formatter.price(fill.price)) to false
        }
    }
    if (text.isNotEmpty()) {
        Text(
            text,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(TRADE_MESSAGE_TAG),
        )
    }
}

@Composable
private fun ReviewStep(state: TradeUiState, viewModel: TradeViewModel) {
    val formatter = LocalMoneyFormatter.current
    val colors = LocalTradeColors.current
    val buy = state.side == Side.BUY
    Text(
        stringResource(if (buy) R.string.trade_title_buy else R.string.trade_title_sell),
        style = MaterialTheme.typography.titleLarge,
        color = if (buy) colors.buy else colors.sell,
    )
    val amount = (
        AmountInput.parse(
            state.input,
            formatter.decimalSeparator,
            state.decimals,
        ) as? AmountParse.Valid
        )?.value
    val amountText = when {
        amount == null -> state.input
        buy -> formatter.usd(Usd.of(amount))
        else -> formatter.btc(Btc.of(amount))
    }
    ReviewRow(stringResource(R.string.trade_review_amount), amountText)
    state.reviewPrice?.let { ReviewRow(stringResource(R.string.trade_review_price), formatter.price(it)) }
    (state.preview as? TradePreview.Estimate)?.fill?.let { fill ->
        val estimate = if (buy) formatter.btc(fill.qty) else formatter.usd(fill.notional)
        ReviewRow(stringResource(R.string.trade_review_estimate), estimate)
    }
    if (state.priceMoved) {
        Text(
            stringResource(R.string.trade_price_updated, state.reviewPrice?.let(formatter::price).orEmpty()),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag(TRADE_MESSAGE_TAG),
        )
    }
    state.error?.let {
        Text(
            orderErrorMessage(it),
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag(TRADE_MESSAGE_TAG),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = viewModel::back, enabled = !state.submitting, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.trade_back))
        }
        Button(
            onClick = viewModel::confirm,
            enabled = !state.submitting,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(TRADE_CONFIRM_TAG),
        ) { Text(stringResource(if (state.priceMoved) R.string.trade_confirm_again else R.string.trade_confirm)) }
    }
}

@Composable
private fun ReviewRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
        Text(value, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ReceiptStep(state: TradeUiState, onDone: () -> Unit) {
    val formatter = LocalMoneyFormatter.current
    val receipt = state.receipt ?: return
    val fill = receipt.fill
    Column(Modifier.testTag(TRADE_RECEIPT_TAG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.trade_done), style = MaterialTheme.typography.titleLarge)
        ReviewRow(stringResource(R.string.trade_receipt_price), formatter.price(fill.price))
        ReviewRow(stringResource(R.string.trade_receipt_qty), formatter.btc(fill.qty))
        ReviewRow(stringResource(R.string.trade_receipt_total), formatter.usd(fill.notional))
        ReviewRow(stringResource(R.string.trade_receipt_usd_after), formatter.usd(fill.walletAfter.usd))
        ReviewRow(stringResource(R.string.trade_receipt_btc_after), formatter.btc(fill.walletAfter.btc))
        ReviewRow(stringResource(R.string.trade_receipt_id), receipt.orderId)
    }
    Button(onClick = onDone, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(TRADE_DONE_TAG)) {
        Text(stringResource(R.string.action_done))
    }
}
