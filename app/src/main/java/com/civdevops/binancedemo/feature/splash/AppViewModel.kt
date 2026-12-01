package com.civdevops.binancedemo.feature.splash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.session.ThemeMode
import com.civdevops.binancedemo.domain.session.UiSettingsStore
import com.civdevops.binancedemo.domain.startup.ProbeResult
import com.civdevops.binancedemo.domain.startup.StartupCoordinator
import com.civdevops.binancedemo.ui.common.SessionWork
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where the app is: still starting (splash on screen), signed out (Login) or signed in (Home). */
sealed interface AppStage {
    data object Starting : AppStage

    data object SignedOut : AppStage

    data class SignedIn(val profile: Profile) : AppStage
}

data class AppUiState(
    val stage: AppStage = AppStage.Starting,
    /** A non-blocking startup warning (spec §6.1); null when there is none or it was dismissed. */
    val warning: ProbeResult? = null,
    val retrying: Boolean = false,
    val theme: ThemeMode = ThemeMode.DARK,
)

/**
 * App-wide state (spec §6.1, §6.2): runs the startup checks once, then follows the signed-in profile.
 * The splash stays up until [AppUiState.stage] leaves [AppStage.Starting] (at most 3 s).
 */
@HiltViewModel
class AppViewModel @Inject constructor(
    private val startup: StartupCoordinator,
    private val session: SessionManager,
    private val uiSettings: UiSettingsStore,
    sessionWork: SessionWork,
) : ViewModel() {

    private data class Local(
        val started: Boolean = false,
        val warning: ProbeResult? = null,
        val retrying: Boolean = false,
    )

    private val local = MutableStateFlow(Local())

    val state: StateFlow<AppUiState> = combine(
        local,
        session.activeProfile,
        uiSettings.themeMode,
    ) { local, profile, theme ->
        AppUiState(
            stage = when {
                !local.started -> AppStage.Starting
                profile == null -> AppStage.SignedOut
                else -> AppStage.SignedIn(profile)
            },
            warning = local.warning,
            retrying = local.retrying,
            theme = theme,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AppUiState())

    val isStarting: Boolean get() = state.value.stage == AppStage.Starting

    init {
        sessionWork.start()
        viewModelScope.launch {
            val result = startup.run()
            local.update { it.copy(started = true, warning = result.warning) }
        }
    }

    fun signOut() {
        viewModelScope.launch { session.signOut() }
    }

    /** Retry on the warning sheet. It respects the cooldown: nothing is sent while paused. */
    fun retryCheck() {
        if (local.value.retrying) return
        local.update { it.copy(retrying = true) }
        viewModelScope.launch {
            val warning = startup.check()
            local.update { it.copy(retrying = false, warning = warning) }
        }
    }

    fun dismissWarning() {
        local.update { it.copy(warning = null) }
    }

    fun setTheme(mode: ThemeMode) {
        viewModelScope.launch { uiSettings.setThemeMode(mode) }
    }
}
