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

/** Buy/sell colours for the current theme. */
@Immutable
data class TradeColors(val buy: Color, val sell: Color)

val LocalTradeColors = staticCompositionLocalOf { TradeColors(buy = BuyGreenDark, sell = SellRedDark) }

/**
 * App theme, dark by default. The theme setting (System/Light/Dark) is passed in as [darkTheme].
 * Dynamic colour is off so the price colours always look the same.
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
