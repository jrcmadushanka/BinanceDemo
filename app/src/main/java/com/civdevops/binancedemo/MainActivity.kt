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
        // Keep the splash until startup is done (max 3 s).
        installSplashScreen().setKeepOnScreenCondition { appViewModel.isStarting }
        super.onCreate(savedInstanceState)
        // Only on a fresh start, after a config change we already handled the route.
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
     * Notification tapped while the app is open. The launcher activity is exported so we can't
     * trust the extra. It's checked against the route allowlist and waits until someone is signed
     * in.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        appViewModel.onDeepLink(intent.getStringExtra(EXTRA_ROUTE))
    }

    companion object {
        /** The only extra we read from an incoming intent, a route key. */
        const val EXTRA_ROUTE = "route"
    }
}
