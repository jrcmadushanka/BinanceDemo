package com.civdevops.binancedemo

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.civdevops.binancedemo.core.designsystem.theme.BinanceDemoTheme
import com.civdevops.binancedemo.ui.BinanceDemoRoot
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // The StartupCoordinator keep-on-screen condition is added in Phase 4/5 (spec §6.1).
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // BinanceDemoTheme is dark by default, so the system bars use light icons regardless of the
        // device's night mode. Phase 4 ties this to the Settings theme choice.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            BinanceDemoTheme {
                BinanceDemoRoot()
            }
        }
    }
}
