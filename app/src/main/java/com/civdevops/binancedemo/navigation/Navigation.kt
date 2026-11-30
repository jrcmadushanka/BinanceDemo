package com.civdevops.binancedemo.navigation

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import com.civdevops.binancedemo.R
import kotlinx.serialization.Serializable

/** Bottom-navigation tabs (spec §1.2 P1). */
@Serializable
data object HomeRoute : NavKey

@Serializable
data object MarketRoute : NavKey

@Serializable
data object PortfolioRoute : NavKey

@Serializable
data object HistoryRoute : NavKey

/** Reached from the top bar. */
@Serializable
data object SettingsRoute : NavKey

@Serializable
data class TradeDetailRoute(val tradeId: String) : NavKey

data class TopLevel(val route: NavKey, @param:StringRes val label: Int, @param:DrawableRes val icon: Int)

val TOP_LEVEL = listOf(
    TopLevel(HomeRoute, R.string.nav_home, com.civdevops.binancedemo.core.designsystem.R.drawable.ic_home),
    TopLevel(MarketRoute, R.string.nav_market, com.civdevops.binancedemo.core.designsystem.R.drawable.ic_market),
    TopLevel(
        PortfolioRoute,
        R.string.nav_portfolio,
        com.civdevops.binancedemo.core.designsystem.R.drawable.ic_portfolio,
    ),
    TopLevel(HistoryRoute, R.string.nav_history, com.civdevops.binancedemo.core.designsystem.R.drawable.ic_history),
)

/**
 * One back stack per tab, kept across configuration changes and process death (Navigation 3
 * "multiple back stacks" recipe). The user always exits through Home ("exit through home").
 */
class NavigationState(
    val startRoute: NavKey,
    private val tabIndex: MutableIntState,
    val backStacks: Map<NavKey, NavBackStack<NavKey>>,
) {
    var topLevelRoute: NavKey
        get() = TOP_LEVEL[tabIndex.intValue].route
        set(value) {
            tabIndex.intValue = TOP_LEVEL.indexOfFirst { it.route == value }
        }

    @Composable
    fun toDecoratedEntries(entryProvider: (NavKey) -> NavEntry<NavKey>): List<NavEntry<NavKey>> {
        val decorated = backStacks.mapValues { (_, stack) ->
            rememberDecoratedNavEntries(
                backStack = stack,
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                ),
                entryProvider = entryProvider,
            )
        }
        val inUse = if (topLevelRoute == startRoute) listOf(startRoute) else listOf(startRoute, topLevelRoute)
        return inUse.flatMap { decorated[it].orEmpty() }
    }
}

@Composable
fun rememberNavigationState(): NavigationState {
    val tabIndex = rememberSaveable { mutableIntStateOf(0) }
    val stacks = mapOf<NavKey, NavBackStack<NavKey>>(
        HomeRoute to rememberNavBackStack(HomeRoute),
        MarketRoute to rememberNavBackStack(MarketRoute),
        PortfolioRoute to rememberNavBackStack(PortfolioRoute),
        HistoryRoute to rememberNavBackStack(HistoryRoute),
    )
    return remember { NavigationState(HomeRoute, tabIndex, stacks) }
}

/** Handles navigation events by updating [state]. */
class Navigator(val state: NavigationState) {
    fun navigate(route: NavKey) {
        if (route in state.backStacks.keys) {
            state.topLevelRoute = route
        } else {
            state.backStacks[state.topLevelRoute]?.add(route)
        }
    }

    fun goBack() {
        val stack = state.backStacks.getValue(state.topLevelRoute)
        if (stack.last() == state.topLevelRoute) {
            state.topLevelRoute = state.startRoute
        } else {
            stack.removeLastOrNull()
        }
    }
}
