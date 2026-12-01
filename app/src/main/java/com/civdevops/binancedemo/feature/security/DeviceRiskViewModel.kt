package com.civdevops.binancedemo.feature.security

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.data.di.ApplicationScope
import com.civdevops.binancedemo.domain.config.ConfigRepository
import com.civdevops.binancedemo.domain.security.DeviceRisk
import com.civdevops.binancedemo.domain.security.DeviceRiskDetector
import com.civdevops.binancedemo.domain.security.RiskBanner
import com.civdevops.binancedemo.domain.security.RiskSignal
import com.civdevops.binancedemo.domain.session.UiSettingsStore
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The installed app's version code: the banner stays dismissed until it changes (spec §6.14). */
data class AppVersion(val code: Long)

/**
 * The device risk result for this process (spec §6.14): detected once, off the main thread, the first
 * time a screen asks. A failing check counts as "nothing found": this is information, never a gate.
 */
@Singleton
class DeviceRiskState @Inject constructor(@ApplicationScope scope: CoroutineScope, detector: DeviceRiskDetector) {
    val risk: StateFlow<DeviceRisk?> = flow {
        val result = try {
            detector.detect()
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
            DeviceRisk.NONE
        }
        emit(result)
    }.stateIn(scope, SharingStarted.Lazily, null)
}

data class DeviceRiskUiState(
    /** Every signal, for Settings → Security; null while the check runs. */
    val signals: Set<RiskSignal>? = null,
    val bannerVisible: Boolean = false,
    val enabled: Boolean = true,
)

/** Home banner and Settings → Security (spec §6.14). Inform only: it never changes trading or sign-in. */
@HiltViewModel
class DeviceRiskViewModel @Inject constructor(
    riskState: DeviceRiskState,
    config: ConfigRepository,
    private val uiSettings: UiSettingsStore,
    private val version: AppVersion,
) : ViewModel() {

    val state: StateFlow<DeviceRiskUiState> = combine(
        riskState.risk,
        config.config,
        uiSettings.riskBannerDismissedVersion,
    ) { risk, appConfig, dismissed ->
        val enabled = appConfig.enableDeviceRiskWarning
        DeviceRiskUiState(
            signals = risk?.signals,
            bannerVisible = RiskBanner.visible(risk, enabled, dismissed, version.code),
            enabled = enabled,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), DeviceRiskUiState())

    fun dismissBanner() {
        viewModelScope.launch { uiSettings.dismissRiskBanner(version.code) }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
