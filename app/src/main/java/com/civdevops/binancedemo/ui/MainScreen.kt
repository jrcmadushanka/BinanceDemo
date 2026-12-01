package com.civdevops.binancedemo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.core.designsystem.R as DesignR
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.push.DeepLinkRoute
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.feature.history.HistoryScreen
import com.civdevops.binancedemo.feature.history.TradeDetailScreen
import com.civdevops.binancedemo.feature.home.HomeScreen
import com.civdevops.binancedemo.feature.market.MarketScreen
import com.civdevops.binancedemo.feature.portfolio.PortfolioScreen
import com.civdevops.binancedemo.feature.settings.SettingsScreen
import com.civdevops.binancedemo.feature.trade.TradeSheet
import com.civdevops.binancedemo.feature.trade.TradeViewModel
import com.civdevops.binancedemo.navigation.HistoryRoute
import com.civdevops.binancedemo.navigation.HomeRoute
import com.civdevops.binancedemo.navigation.MarketRoute
import com.civdevops.binancedemo.navigation.Navigator
import com.civdevops.binancedemo.navigation.PortfolioRoute
import com.civdevops.binancedemo.navigation.SettingsRoute
import com.civdevops.binancedemo.navigation.TOP_LEVEL
import com.civdevops.binancedemo.navigation.TradeDetailRoute
import com.civdevops.binancedemo.navigation.rememberNavigationState
import com.civdevops.binancedemo.ui.common.ConnectionChip
import com.civdevops.binancedemo.ui.common.IntegrityBanner
import com.civdevops.binancedemo.ui.common.MarketBanner

const val SETTINGS_BUTTON_TAG = "settings_button"

/** The signed-in app: top bar, shared banner, four tabs and the trade sheet (spec §1.2 P1). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(profile: Profile, pendingRoute: DeepLinkRoute? = null, onRouteHandled: () -> Unit = {}) {
    val navigationState = rememberNavigationState()
    val navigator = remember(navigationState) { Navigator(navigationState) }
    LaunchedEffect(pendingRoute) {
        if (pendingRoute != null) {
            navigator.navigate(pendingRoute.toNavKey())
            onRouteHandled()
        }
    }
    val tradeViewModel: TradeViewModel = hiltViewModel()
    val shell: ShellViewModel = hiltViewModel()
    val status by shell.status.collectAsStateWithLifecycle()
    val integrityLocked by shell.integrityLocked.collectAsStateWithLifecycle()
    val currentStack = navigationState.backStacks.getValue(navigationState.topLevelRoute)
    val onSubScreen = currentStack.size > 1
    val openTrade: (Side) -> Unit = tradeViewModel::open

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.app_name))
                        Spacer(Modifier.width(12.dp))
                        ConnectionChip(status)
                    }
                },
                navigationIcon = {
                    if (onSubScreen) {
                        IconButton(onClick = navigator::goBack) {
                            Icon(painterResource(DesignR.drawable.ic_back), stringResource(R.string.nav_back))
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = { navigator.navigate(SettingsRoute) },
                        modifier = Modifier.testTag(SETTINGS_BUTTON_TAG),
                    ) {
                        Icon(painterResource(DesignR.drawable.ic_settings), stringResource(R.string.nav_settings))
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                TOP_LEVEL.forEach { item ->
                    NavigationBarItem(
                        selected = item.route == navigationState.topLevelRoute,
                        onClick = { navigator.navigate(item.route) },
                        icon = { Icon(painterResource(item.icon), contentDescription = null) },
                        label = { Text(stringResource(item.label)) },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (integrityLocked) IntegrityBanner(onReset = { navigator.navigate(PortfolioRoute) })
            MarketBanner(status)
            NavDisplay(
                entries = navigationState.toDecoratedEntries(
                    entryProvider {
                        entry<HomeRoute> {
                            HomeScreen(
                                onTrade = openTrade,
                                onViewAll = { navigator.navigate(HistoryRoute) },
                                onTradeClick = { navigator.navigate(TradeDetailRoute(it)) },
                            )
                        }
                        entry<MarketRoute> { MarketScreen(onTrade = openTrade) }
                        entry<PortfolioRoute> { PortfolioScreen() }
                        entry<HistoryRoute> {
                            HistoryScreen(onTradeClick = { navigator.navigate(TradeDetailRoute(it)) })
                        }
                        entry<TradeDetailRoute> { key -> TradeDetailScreen(key.tradeId) }
                        entry<SettingsRoute> { SettingsScreen(profile) }
                    },
                ),
                onBack = navigator::goBack,
                modifier = Modifier.weight(1f),
            )
        }
    }
    TradeSheet(tradeViewModel)
}

/** The allowlisted routes map onto the tabs (spec §6.10). */
private fun DeepLinkRoute.toNavKey(): NavKey = when (this) {
    DeepLinkRoute.HOME -> HomeRoute
    DeepLinkRoute.HISTORY -> HistoryRoute
    DeepLinkRoute.MARKET -> MarketRoute
}
