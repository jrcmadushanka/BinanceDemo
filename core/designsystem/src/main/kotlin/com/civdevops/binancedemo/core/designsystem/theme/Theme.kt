package com.civdevops.binancedemo.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = Amber,
    onPrimary = Ink,
    secondary = Slate,
    background = Ink,
    onBackground = Paper,
    surface = InkSurface,
    onSurface = Paper,
    surfaceVariant = InkSurfaceHigh,
    onSurfaceVariant = Slate,
)

private val LightColors = lightColorScheme(
    primary = AmberDark,
    onPrimary = PaperSurface,
    secondary = SlateDark,
    background = Paper,
    onBackground = Ink,
    surface = PaperSurface,
    onSurface = Ink,
    onSurfaceVariant = SlateDark,
)

/** Buy/sell colours for the active theme. */
@Immutable
data class TradeColors(val buy: Color, val sell: Color)

val LocalTradeColors = staticCompositionLocalOf { TradeColors(buy = BuyGreenDark, sell = SellRedDark) }

/**
 * BinanceDemo theme. Dark is the default (spec §10). The Settings theme choice (System/Light/Dark)
 * arrives in Phase 4 and passes [darkTheme] in. Dynamic colour is off so price colours stay consistent.
 */
@Composable
fun BinanceDemoTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
    val tradeColors = if (darkTheme) {
        TradeColors(buy = BuyGreenDark, sell = SellRedDark)
    } else {
        TradeColors(buy = BuyGreenLight, sell = SellRedLight)
    }
    CompositionLocalProvider(LocalTradeColors provides tradeColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = BinanceDemoTypography,
            content = content,
        )
    }
}
