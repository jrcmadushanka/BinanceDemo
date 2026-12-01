package com.civdevops.binancedemo.feature.trade

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.core.designsystem.format.MoneyFormatter
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.money.AmountInput
import com.civdevops.binancedemo.domain.money.AmountParse
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Decimal
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Scales
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.push.TradeNotifier
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.IdGenerator
import com.civdevops.binancedemo.domain.trading.Fill
import com.civdevops.binancedemo.domain.trading.OrderError
import com.civdevops.binancedemo.domain.trading.OrderRequest
import com.civdevops.binancedemo.domain.trading.OrderResult
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrder
import com.civdevops.binancedemo.domain.trading.PlaceOrderCommand
import com.civdevops.binancedemo.domain.trading.PortfolioRepository
import com.civdevops.binancedemo.domain.trading.Quote
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.TradePreview
import com.civdevops.binancedemo.domain.trading.TradingRulesProvider
import com.civdevops.binancedemo.domain.trading.Wallet
import com.civdevops.binancedemo.ui.common.sampledQuote
import com.civdevops.binancedemo.ui.common.wallet
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TradeStep { EDIT, REVIEW, DONE }

/** A completed order for the receipt (spec §6.6). */
data class Receipt(val orderId: String, val fill: Fill)

data class TradeUiState(
    val open: Boolean = false,
    val side: Side = Side.BUY,
    val input: String = "",
    val step: TradeStep = TradeStep.EDIT,
    val wallet: Wallet? = null,
    val price: Price? = null,
    val preview: TradePreview = TradePreview.Empty,
    /** The price shown on Review; Confirm compares the live price with it. */
    val reviewPrice: Price? = null,
    /** "Price updated": the price moved more than 0.5 % since Review; the next Confirm proceeds. */
    val priceMoved: Boolean = false,
    val submitting: Boolean = false,
    val receipt: Receipt? = null,
    /** Why the last Confirm failed, shown in the sheet. */
    val error: OrderError? = null,
) {
    val canReview: Boolean get() = step == TradeStep.EDIT && preview is TradePreview.Estimate
    val decimals: Int get() = decimalsFor(side)
}

internal fun decimalsFor(side: Side): Int = if (side == Side.BUY) Scales.USD else Scales.BTC

private fun movedSinceReview(reviewed: Price?, quote: Quote): Boolean =
    reviewed != null && TradePreview.priceMoved(reviewed, quote.price)

private fun request(side: Side, value: Decimal): OrderRequest =
    if (side == Side.BUY) OrderRequest.Buy(Usd.of(value)) else OrderRequest.Sell(Btc.of(value))

/**
 * The trade sheet (spec §6.6). The draft (side, amount, step, order id) lives in [SavedStateHandle],
 * so it survives rotation and process death; a Confirm never resumes on its own after process death,
 * because "submitting" is not saved. The quote is captured once, at Confirm, and the use case decides.
 */
@HiltViewModel
@Suppress("LongParameterList") // Each dependency is one input of the order flow; Hilt builds it.
class TradeViewModel @Inject constructor(
    private val saved: SavedStateHandle,
    private val session: SessionManager,
    portfolio: PortfolioRepository,
    private val market: MarketRepository,
    private val rules: TradingRulesProvider,
    private val elapsed: ElapsedClock,
    private val placeOrder: PlaceMarketOrder,
    private val ids: IdGenerator,
    private val formatter: MoneyFormatter,
    private val notifier: TradeNotifier,
) : ViewModel() {

    private data class Transient(
        val submitting: Boolean = false,
        val priceMoved: Boolean = false,
        val receipt: Receipt? = null,
        val error: OrderError? = null,
    )

    private val transient = MutableStateFlow(Transient())

    private val draft = combine(
        saved.getStateFlow(KEY_OPEN, false),
        saved.getStateFlow(KEY_SIDE, Side.BUY.name),
        saved.getStateFlow(KEY_INPUT, ""),
        saved.getStateFlow(KEY_STEP, TradeStep.EDIT.name),
        saved.getStateFlow<String?>(KEY_REVIEW_PRICE, null),
    ) { open, side, input, step, reviewPrice ->
        Draft(open, Side.valueOf(side), input, TradeStep.valueOf(step), reviewPrice?.let(Price::parse))
    }

    private data class Draft(
        val open: Boolean,
        val side: Side,
        val input: String,
        val step: TradeStep,
        val reviewPrice: Price?,
    )

    val state: StateFlow<TradeUiState> = combine(
        draft,
        session.wallet(portfolio),
        market.sampledQuote(),
        // Re-evaluate the gates as soon as staleness or a halt changes, not only on the next tick.
        combine(market.stale, market.halted) { stale, halted -> stale to halted },
        transient,
    ) { draft, wallet, quote, _, transient ->
        val parsed = AmountInput.parse(draft.input, formatter.decimalSeparator, decimalsFor(draft.side))
        val preview = TradePreview.of(wallet, quote, draft.side, parsed, rules.current(), elapsed.elapsedMillis())
        TradeUiState(
            open = draft.open,
            side = draft.side,
            input = draft.input,
            // A restored DONE step without its receipt (process death) is simply closed.
            step = if (draft.step == TradeStep.DONE && transient.receipt == null) TradeStep.EDIT else draft.step,
            wallet = wallet,
            price = quote?.price,
            preview = preview,
            reviewPrice = draft.reviewPrice,
            priceMoved = transient.priceMoved,
            submitting = transient.submitting,
            receipt = transient.receipt,
            error = transient.error,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, TradeUiState())

    /** Opens the sheet. A new order id is made each time a fresh sheet opens (spec §6.6). */
    fun open(side: Side) {
        saved[KEY_OPEN] = true
        saved[KEY_SIDE] = side.name
        saved[KEY_INPUT] = ""
        saved[KEY_STEP] = TradeStep.EDIT.name
        saved[KEY_REVIEW_PRICE] = null
        saved[KEY_ORDER_ID] = ids.newId()
        transient.value = Transient()
    }

    fun close() {
        if (transient.value.submitting) return
        saved[KEY_OPEN] = false
        saved[KEY_STEP] = TradeStep.EDIT.name
        transient.value = Transient()
    }

    fun selectSide(side: Side) {
        if (state.value.step != TradeStep.EDIT || side.name == saved[KEY_SIDE]) return
        saved[KEY_SIDE] = side.name
        saved[KEY_INPUT] = ""
    }

    /** Every edit and paste is cleaned: digits and one decimal separator, at most 2 (USD) or 8 (BTC) decimals. */
    fun onInput(raw: String) {
        val side = Side.valueOf(saved[KEY_SIDE] ?: Side.BUY.name)
        saved[KEY_INPUT] = AmountInput.sanitize(raw, formatter.decimalSeparator, decimalsFor(side))
        transient.update { it.copy(error = null) }
    }

    /** Max: the whole USD balance for a buy, the whole BTC balance for a sell. */
    fun max() {
        val wallet = state.value.wallet ?: return
        val side = state.value.side
        val value = if (side == Side.BUY) wallet.usd.value else wallet.btc.value
        saved[KEY_INPUT] = formatter.plain(value, decimalsFor(side))
    }

    fun review() {
        val current = state.value
        if (!current.canReview) return
        saved[KEY_REVIEW_PRICE] = current.price?.toPlain()
        saved[KEY_STEP] = TradeStep.REVIEW.name
    }

    fun back() {
        if (transient.value.submitting) return
        saved[KEY_STEP] = TradeStep.EDIT.name
        transient.update { it.copy(priceMoved = false, error = null) }
    }

    /**
     * Confirm (spec §6.6): disables itself, captures the quote once, and places the order with the
     * order id made when the sheet opened. If the price moved more than 0.5 % since Review it shows
     * "Price updated" and waits for a second Confirm instead.
     */
    fun confirm() {
        val current = state.value
        if (current.submitting || current.step != TradeStep.REVIEW) return
        transient.update { it.copy(submitting = true, error = null) }
        val quote = market.quote.value
        if (!current.priceMoved && quote != null && movedSinceReview(current.reviewPrice, quote)) {
            saved[KEY_REVIEW_PRICE] = quote.price.toPlain()
            transient.update { it.copy(submitting = false, priceMoved = true) }
            return
        }
        viewModelScope.launch {
            val result = submit(current, quote)
            transient.update {
                when (result) {
                    is OrderResult.Filled -> it.copy(submitting = false, receipt = Receipt(orderId(), result.fill))
                    is OrderResult.Rejected -> it.copy(submitting = false, priceMoved = false, error = result.error)
                }
            }
            if (result is OrderResult.Filled) {
                saved[KEY_STEP] = TradeStep.DONE.name
                // A local receipt on the trade_activity channel (spec §6.10), if notifications are allowed.
                notifier.tradeFilled(result.fill)
            }
        }
    }

    private suspend fun submit(current: TradeUiState, quote: Quote?): OrderResult {
        val profile = session.activeProfile.first()
        val parsed = AmountInput.parse(current.input, formatter.decimalSeparator, current.decimals)
        val value = (parsed as? AmountParse.Valid)?.value
        return when {
            profile == null -> OrderResult.Rejected(OrderError.NoProfile)
            value == null -> OrderResult.Rejected(OrderError.InvalidAmount)
            else -> placeOrder(PlaceOrderCommand(profile.id, orderId(), request(current.side, value), quote))
        }
    }

    private fun orderId(): String = saved[KEY_ORDER_ID] ?: ids.newId().also { saved[KEY_ORDER_ID] = it }

    private companion object {
        const val KEY_OPEN = "trade_open"
        const val KEY_SIDE = "trade_side"
        const val KEY_INPUT = "trade_input"
        const val KEY_STEP = "trade_step"
        const val KEY_REVIEW_PRICE = "trade_review_price"
        const val KEY_ORDER_ID = "trade_order_id"
    }
}
