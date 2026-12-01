package com.civdevops.binancedemo

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.civdevops.binancedemo.core.designsystem.format.MoneyFormatter
import com.civdevops.binancedemo.domain.session.ThemeMode
import com.civdevops.binancedemo.feature.splash.AppViewModel
import com.civdevops.binancedemo.ui.BinanceDemoRoot
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var formatter: MoneyFormatter

    private val appViewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // The splash stays until startup finishes, which is bounded at 3 s (spec §6.1).
        installSplashScreen().setKeepOnScreenCondition { appViewModel.isStarting }
        super.onCreate(savedInstanceState)
        // Only on a fresh start: after a configuration change the route was already taken.
        if (savedInstanceState == null) appViewModel.onDeepLink(intent.getStringExtra(EXTRA_ROUTE))
        setContent {
            val state by appViewModel.state.collectAsStateWithLifecycle()
            val dark = when (state.theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LaunchedEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            BinanceDemoRoot(appViewModel, formatter)
        }
    }

    /**
     * A notification tap while the app is open. The launcher activity is exported, so the extra is
     * untrusted: it is parsed against the route allowlist and waits for a signed-in profile.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        appViewModel.onDeepLink(intent.getStringExtra(EXTRA_ROUTE))
    }

    companion object {
        /** The only extra read from an incoming intent: a route key (spec §6.10). */
        const val EXTRA_ROUTE = "route"
    }
}
