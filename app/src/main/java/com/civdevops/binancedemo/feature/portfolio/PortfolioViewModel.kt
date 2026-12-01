package com.civdevops.binancedemo.feature.portfolio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.domain.config.ConfigRepository
import com.civdevops.binancedemo.domain.integrity.IntegrityMonitor
import com.civdevops.binancedemo.domain.market.ConnectionStatus
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.portfolio.PortfolioMath
import com.civdevops.binancedemo.domain.portfolio.PortfolioSummary
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.trading.PortfolioRepository
import com.civdevops.binancedemo.domain.trading.Wallet
import com.civdevops.binancedemo.ui.common.ConnectionStatusSource
import com.civdevops.binancedemo.ui.common.sampledQuote
import com.civdevops.binancedemo.ui.common.trades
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

/** The reset dialog (spec §6.7): the user must type the confirmation word. */
data class ResetDialog(val typed: String = "", val running: Boolean = false) {
    val confirmed: Boolean get() = typed.trim().equals(RESET_WORD, ignoreCase = false)

    companion object {
        const val RESET_WORD = "RESET"
    }
}

data class PortfolioUiState(
    val loading: Boolean = true,
    val wallet: Wallet? = null,
    /** The profile's stored starting balance, restored by a reset (spec §6.7). */
    val initialUsd: Usd? = null,
    val summary: PortfolioSummary? = null,
    val status: ConnectionStatus = ConnectionStatus.Connecting,
    val resetEnabled: Boolean = true,
    val resetDialog: ResetDialog? = null,
    val resetDone: Boolean = false,
)

@HiltViewModel
class PortfolioViewModel @Inject constructor(
    private val session: SessionManager,
    private val portfolio: PortfolioRepository,
    market: MarketRepository,
    config: ConfigRepository,
    statusSource: ConnectionStatusSource,
    private val integrity: IntegrityMonitor,
) : ViewModel() {

    private data class Local(val dialog: ResetDialog? = null, val resetDone: Boolean = false)

    private val local = MutableStateFlow(Local())

    private val account = combine(session.activeProfile, session.wallet(portfolio), session.trades(portfolio)) {
            profile,
            wallet,
            trades,
        ->
        Triple(profile, wallet, trades)
    }

    val state: StateFlow<PortfolioUiState> = combine(
        account,
        market.sampledQuote(),
        statusSource.status,
        config.config,
        local,
    ) { (profile, wallet, trades), quote, status, appConfig, local ->
        val price = quote?.price.takeIf { status.isLive }
        PortfolioUiState(
            loading = wallet == null,
            wallet = wallet,
            initialUsd = profile?.initialUsd,
            summary = wallet?.let { PortfolioMath.summary(it, price, profile?.initialUsd ?: it.usd, trades) },
            status = status,
            resetEnabled = appConfig.enablePortfolioReset,
            resetDialog = local.dialog,
            resetDone = local.resetDone,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), PortfolioUiState())

    fun openReset() = local.update { it.copy(dialog = ResetDialog(), resetDone = false) }

    fun onResetTyped(text: String) = local.update { it.copy(dialog = it.dialog?.copy(typed = text)) }

    fun dismissReset() = local.update { if (it.dialog?.running == true) it else it.copy(dialog = null) }

    /** One transaction: clear trades, restore the initial credit (spec §6.7). Only after the typed confirmation. */
    fun confirmReset() {
        val dialog = local.value.dialog ?: return
        if (!dialog.confirmed || dialog.running) return
        local.update { it.copy(dialog = dialog.copy(running = true)) }
        viewModelScope.launch {
            val profile = session.activeProfile.first()
            val done = profile != null && portfolio.resetPortfolio(profile.id)
            // A reset is the only way out of IntegrityLocked (spec §9.4): re-check the fresh ledger.
            if (done) integrity.verify(profile.id)
            local.update { it.copy(dialog = null, resetDone = done) }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
