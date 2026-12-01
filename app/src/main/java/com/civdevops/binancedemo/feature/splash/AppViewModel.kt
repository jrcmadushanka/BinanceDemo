package com.civdevops.binancedemo.feature.splash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.push.DeepLinkRoute
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.session.ThemeMode
import com.civdevops.binancedemo.domain.session.UiSettingsStore
import com.civdevops.binancedemo.domain.startup.LocalStorage
import com.civdevops.binancedemo.domain.startup.ProbeResult
import com.civdevops.binancedemo.domain.startup.RecoveryReason
import com.civdevops.binancedemo.domain.startup.StartupCoordinator
import com.civdevops.binancedemo.domain.startup.StorageStatus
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

    /** The local portfolio cannot be opened (spec §6.12). Only "Start fresh" leads on. */
    data class Recovery(val reason: RecoveryReason) : AppStage
}

data class AppUiState(
    val stage: AppStage = AppStage.Starting,
    /** A non-blocking startup warning (spec §6.1); null when there is none or it was dismissed. */
    val warning: ProbeResult? = null,
    val retrying: Boolean = false,
    /** "Start fresh" is running. */
    val recovering: Boolean = false,
    /** A notification route waiting for a signed-in profile (the auth gate, spec §6.10). */
    val pendingRoute: DeepLinkRoute? = null,
    /** Show the notification explanation (first sign-in only). The UI still checks the permission. */
    val offerNotifications: Boolean = false,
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
    private val storage: LocalStorage,
    sessionWork: SessionWork,
) : ViewModel() {

    private data class Local(
        val started: Boolean = false,
        val warning: ProbeResult? = null,
        val retrying: Boolean = false,
        val recovering: Boolean = false,
        val pendingRoute: DeepLinkRoute? = null,
    )

    private val local = MutableStateFlow(Local())

    val state: StateFlow<AppUiState> = combine(
        local,
        session.activeProfile,
        uiSettings.themeMode,
        storage.status,
        uiSettings.notificationPromptShown,
    ) { local, profile, theme, storage, promptShown ->
        AppUiState(
            stage = when {
                // Recovery wins over everything, also when the open fails after the splash timeout.
                storage is StorageStatus.NeedsRecovery -> AppStage.Recovery(storage.reason)

                !local.started -> AppStage.Starting

                profile == null -> AppStage.SignedOut

                else -> AppStage.SignedIn(profile)
            },
            warning = local.warning,
            retrying = local.retrying,
            recovering = local.recovering,
            pendingRoute = local.pendingRoute.takeIf { profile != null },
            offerNotifications = profile != null && local.started && !promptShown,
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

    /**
     * Recovery "Start fresh" (spec §6.12): deletes the unreadable portfolio and its key, then opens a
     * new one. Only called after the typed confirmation; never automatic.
     */
    fun startFresh() {
        if (local.value.recovering) return
        local.update { it.copy(recovering = true) }
        viewModelScope.launch {
            try {
                if (storage.startFresh() == StorageStatus.Ready) session.signOut()
            } finally {
                local.update { it.copy(recovering = false, started = true) }
            }
        }
    }

    /** A route from a notification tap; kept until a profile is signed in. Unknown routes are Home. */
    fun onDeepLink(raw: String?) {
        val route = DeepLinkRoute.parse(raw) ?: return
        local.update { it.copy(pendingRoute = route) }
    }

    fun routeHandled() {
        local.update { it.copy(pendingRoute = null) }
    }

    /** The explanation was shown once (allowed or not): it is never shown again (spec §6.10). */
    fun notificationPromptDone() {
        viewModelScope.launch { uiSettings.setNotificationPromptShown() }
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
