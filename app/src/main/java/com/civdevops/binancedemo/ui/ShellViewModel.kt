package com.civdevops.binancedemo.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.domain.market.ConnectionStatus
import com.civdevops.binancedemo.ui.common.ConnectionStatusSource
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/** The status shown by the top bar and the shared banner (spec §6.4, §10). */
@HiltViewModel
class ShellViewModel @Inject constructor(source: ConnectionStatusSource) : ViewModel() {
    val status: StateFlow<ConnectionStatus> =
        source.status.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            ConnectionStatus.Connecting,
        )

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
