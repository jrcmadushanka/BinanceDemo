package com.civdevops.binancedemo.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.domain.integrity.IntegrityMonitor
import com.civdevops.binancedemo.domain.integrity.IntegrityStatus
import com.civdevops.binancedemo.domain.market.ConnectionStatus
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.ui.common.ConnectionStatusSource
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The status shown by the top bar and the shared banners (spec §6.4, §9.4, §10). */
@HiltViewModel
class ShellViewModel @Inject constructor(
    source: ConnectionStatusSource,
    session: SessionManager,
    integrity: IntegrityMonitor,
) : ViewModel() {
    val status: StateFlow<ConnectionStatus> =
        source.status.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            ConnectionStatus.Connecting,
        )

    /** True while the signed-in profile's ledger failed its check: trading is refused until a reset. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val integrityLocked: StateFlow<Boolean> = session.activeProfile
        .flatMapLatest { profile -> profile?.let { integrity.status(it.id) } ?: flowOf(IntegrityStatus.Unchecked) }
        .map { it is IntegrityStatus.Locked }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
