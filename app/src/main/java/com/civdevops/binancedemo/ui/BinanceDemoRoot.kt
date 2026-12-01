package com.civdevops.binancedemo.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.civdevops.binancedemo.core.designsystem.format.MoneyFormatter
import com.civdevops.binancedemo.core.designsystem.theme.BinanceDemoTheme
import com.civdevops.binancedemo.domain.session.ThemeMode
import com.civdevops.binancedemo.feature.auth.LoginRoute
import com.civdevops.binancedemo.feature.recovery.RecoveryScreen
import com.civdevops.binancedemo.feature.splash.AppStage
import com.civdevops.binancedemo.feature.splash.AppViewModel
import com.civdevops.binancedemo.feature.splash.StartupWarningSheet
import com.civdevops.binancedemo.push.NotificationPrompt
import com.civdevops.binancedemo.ui.common.LocalMoneyFormatter

/** Splash → Login → Home (spec §1.2 P1). Signing out returns to Login; Main is only built when signed in. */
@Composable
fun BinanceDemoRoot(appViewModel: AppViewModel, formatter: MoneyFormatter) {
    val state by appViewModel.state.collectAsStateWithLifecycle()
    val dark = when (state.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    CompositionLocalProvider(LocalMoneyFormatter provides formatter) {
        BinanceDemoTheme(darkTheme = dark) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxSize()) {
                    when (val stage = state.stage) {
                        // The system splash covers this until startup finishes (at most 3 s).
                        AppStage.Starting -> Unit

                        AppStage.SignedOut -> LoginRoute()

                        is AppStage.SignedIn -> {
                            MainScreen(stage.profile, state.pendingRoute, appViewModel::routeHandled)
                            if (state.offerNotifications) NotificationPrompt(appViewModel::notificationPromptDone)
                        }

                        is AppStage.Recovery -> RecoveryScreen(stage.reason, state.recovering, appViewModel::startFresh)
                    }
                }
                val warning = state.warning
                if (warning != null && state.stage != AppStage.Starting) {
                    StartupWarningSheet(warning, state.retrying, appViewModel::retryCheck, appViewModel::dismissWarning)
                }
            }
        }
    }
}
