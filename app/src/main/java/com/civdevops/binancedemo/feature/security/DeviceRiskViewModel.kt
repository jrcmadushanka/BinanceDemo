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

/** Version code of the installed app. A dismissed banner stays hidden until this changes. */
data class AppVersion(val code: Long)

/**
 * Device risk result for this process. Checked once off the main thread, the first time a screen
 * asks. If a check crashes we count it as "nothing found", since this is just info and never blocks
 * anything.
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
    /** All signals for Settings > Security. Null while the check is running. */
    val signals: Set<RiskSignal>? = null,
    val bannerVisible: Boolean = false,
    val enabled: Boolean = true,
)

/** Home banner and Settings > Security. Just information, it never changes trading or sign in. */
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
