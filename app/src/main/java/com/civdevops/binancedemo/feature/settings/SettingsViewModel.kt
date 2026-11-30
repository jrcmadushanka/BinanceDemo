package com.civdevops.binancedemo.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.data.binance.BinanceGateway
import com.civdevops.binancedemo.data.binance.MarketStreamManager
import com.civdevops.binancedemo.domain.market.ConnectionStatus
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.session.ThemeMode
import com.civdevops.binancedemo.domain.session.UiSettingsStore
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.ui.common.ConnectionStatusSource
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Connection diagnostics (spec §6.9): host in use, cooldown, server-clock offset, dropped frames. */
data class Diagnostics(
    val restHost: String = "",
    val status: ConnectionStatus = ConnectionStatus.Connecting,
    val rateLimit: RateLimitState = RateLimitState.Open,
    val clockOffsetMs: Long? = null,
    val droppedFrames: Long = 0,
)

data class SettingsUiState(
    val profile: Profile? = null,
    val theme: ThemeMode = ThemeMode.DARK,
    val diagnostics: Diagnostics = Diagnostics(),
)

/**
 * Settings (spec §6.9), Phase 4 scope: profile and sign out, theme, diagnostics and the paper-trading
 * disclaimer. Security info and notification preferences arrive with Phases 5–6.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val session: SessionManager,
    private val uiSettings: UiSettingsStore,
    gateway: BinanceGateway,
    stream: MarketStreamManager,
    serverClock: ServerClock,
    statusSource: ConnectionStatusSource,
) : ViewModel() {

    private val diagnostics = combine(
        gateway.host,
        statusSource.status,
        gateway.rateLimit,
        stream.droppedMessages,
    ) { host, status, rateLimit, dropped ->
        Diagnostics(host.rest, status, rateLimit, serverClock.offsetMs, dropped)
    }

    val state: StateFlow<SettingsUiState> = combine(session.activeProfile, uiSettings.themeMode, diagnostics) {
            profile,
            theme,
            diagnostics,
        ->
        SettingsUiState(profile, theme, diagnostics)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), SettingsUiState())

    fun setTheme(mode: ThemeMode) {
        viewModelScope.launch { uiSettings.setThemeMode(mode) }
    }

    /** Signs out; data stays on the device (spec §6.2). */
    fun signOut() {
        viewModelScope.launch { session.signOut() }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
