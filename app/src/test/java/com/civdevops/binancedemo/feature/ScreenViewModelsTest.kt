package com.civdevops.binancedemo.feature

import com.civdevops.binancedemo.core.testing.MainDispatcherRule
import com.civdevops.binancedemo.domain.config.AppConfig
import com.civdevops.binancedemo.domain.integrity.IntegrityStatus
import com.civdevops.binancedemo.domain.market.ConnectionStatus
import com.civdevops.binancedemo.domain.market.StreamState
import com.civdevops.binancedemo.domain.market.SuspendReason
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.network.NetworkStatus
import com.civdevops.binancedemo.domain.push.DeepLinkRoute
import com.civdevops.binancedemo.domain.session.ThemeMode
import com.civdevops.binancedemo.domain.startup.ProbeResult
import com.civdevops.binancedemo.domain.startup.RecoveryReason
import com.civdevops.binancedemo.domain.startup.StorageStatus
import com.civdevops.binancedemo.domain.trading.OrderError
import com.civdevops.binancedemo.domain.trading.OrderRequest
import com.civdevops.binancedemo.domain.trading.OrderResult
import com.civdevops.binancedemo.domain.trading.PlaceOrderCommand
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.feature.history.HistoryFilter
import com.civdevops.binancedemo.feature.history.HistoryViewModel
import com.civdevops.binancedemo.feature.home.HomeViewModel
import com.civdevops.binancedemo.feature.home.PriceMove
import com.civdevops.binancedemo.feature.market.ChartState
import com.civdevops.binancedemo.feature.market.MarketViewModel
import com.civdevops.binancedemo.feature.portfolio.PortfolioViewModel
import com.civdevops.binancedemo.feature.recovery.isStartFreshConfirmed
import com.civdevops.binancedemo.feature.splash.AppStage
import com.civdevops.binancedemo.feature.splash.AppViewModel
import com.civdevops.binancedemo.testing.TestGraph
import com.civdevops.binancedemo.ui.ShellViewModel
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Spec §11.1 ViewModels: state mapping for live, stale, offline and rate-limited, plus each screen's actions. */
@OptIn(ExperimentalCoroutinesApi::class)
class ScreenViewModelsTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val g = TestGraph()

    /** Keeps a WhileSubscribed state flow active, like a screen collecting it. */
    private fun <T> TestScope.collecting(flow: StateFlow<T>): StateFlow<T> {
        backgroundScope.launch { flow.collect {} }
        settle()
        return flow
    }

    private fun TestScope.settle() {
        advanceTimeBy(300)
        runCurrent()
    }

    private suspend fun buy(usd: String, orderId: String = "o-$usd") {
        val profile = g.session.restore()!!
        g.placeOrder(PlaceOrderCommand(profile.id, orderId, OrderRequest.Buy(Usd.parse(usd)), g.feed.quote.value))
    }

    // App / splash

    private fun TestScope.app() =
        AppViewModel(g.startup, g.session, g.uiSettings, g.storage, g.sessionWork(backgroundScope))

    @Test
    fun app_startsSignedOut_thenTheDemoSignsIn_andSignOutReturnsToLogin() = runTest {
        val vm = app()
        settle()
        assertEquals(AppStage.SignedOut, vm.state.value.stage)
        assertFalse(vm.isStarting)
        assertEquals(1, g.marketRestored)

        g.session.startDemo()
        settle()
        val stage = vm.state.value.stage as AppStage.SignedIn
        assertEquals(Usd.parse("10000.00"), stage.profile.initialUsd)

        vm.signOut()
        settle()
        assertEquals(AppStage.SignedOut, vm.state.value.stage)
    }

    @Test
    fun app_restoresTheSession_andShowsTheProbeWarning_untilDismissed() = runTest {
        g.session.startDemo()
        g.probe.result = ProbeResult.Unreachable
        val vm = app()
        settle()

        assertTrue(vm.state.value.stage is AppStage.SignedIn)
        assertEquals(ProbeResult.Unreachable, vm.state.value.warning)

        g.probe.result = ProbeResult.Ok
        vm.retryCheck()
        settle()
        assertNull(vm.state.value.warning)

        g.probe.result = ProbeResult.TlsFailure
        vm.retryCheck()
        settle()
        assertEquals(ProbeResult.TlsFailure, vm.state.value.warning)
        vm.dismissWarning()
        settle()
        assertNull(vm.state.value.warning)
    }

    @Test
    fun app_anUnreadablePortfolio_showsRecovery_andStartFreshLeadsToLogin() = runTest {
        g.session.startDemo()
        g.storage.result = StorageStatus.NeedsRecovery(RecoveryReason.UNREADABLE)
        val vm = app()
        settle()
        assertEquals(AppStage.Recovery(RecoveryReason.UNREADABLE), vm.state.value.stage)
        assertEquals("nothing deleted without confirmation", 0, g.storage.freshStarts)

        vm.startFresh()
        settle()

        assertEquals(1, g.storage.freshStarts)
        assertEquals(AppStage.SignedOut, vm.state.value.stage)
        assertFalse(vm.state.value.recovering)
    }

    @Test
    fun startFresh_onlyRunsOnce_whileWorking() = runTest {
        g.storage.result = StorageStatus.NeedsRecovery(RecoveryReason.KEY_UNAVAILABLE)
        val gate = CompletableDeferred<Unit>()
        g.storage.beforeStartFresh = { gate.await() }
        val vm = app()
        settle()

        vm.startFresh()
        settle()
        assertTrue(vm.state.value.recovering)
        vm.startFresh()
        gate.complete(Unit)
        settle()

        assertEquals(1, g.storage.freshStarts)
        assertFalse(vm.state.value.recovering)
    }

    @Test
    fun aDeepLink_waitsForSignIn_thenIsHandledOnce() = runTest {
        val vm = app()
        settle()

        vm.onDeepLink("history")
        settle()
        assertNull("behind the auth gate while signed out", vm.state.value.pendingRoute)

        g.session.startDemo()
        settle()
        assertEquals(DeepLinkRoute.HISTORY, vm.state.value.pendingRoute)

        vm.routeHandled()
        settle()
        assertNull(vm.state.value.pendingRoute)
    }

    @Test
    fun anUnknownDeepLink_goesHome_andNoExtraMeansNoLink() = runTest {
        g.session.startDemo()
        val vm = app()
        settle()

        vm.onDeepLink(null)
        settle()
        assertNull(vm.state.value.pendingRoute)

        vm.onDeepLink("settings")
        settle()
        assertEquals(DeepLinkRoute.HOME, vm.state.value.pendingRoute)
    }

    @Test
    fun theNotificationExplanation_isOfferedOnce_afterSignIn() = runTest {
        g.uiSettings.notificationPromptShown.value = false
        val vm = app()
        settle()
        assertFalse("not before sign-in", vm.state.value.offerNotifications)

        g.session.startDemo()
        settle()
        assertTrue(vm.state.value.offerNotifications)

        vm.notificationPromptDone()
        settle()
        assertFalse(vm.state.value.offerNotifications)
        assertTrue(g.uiSettings.notificationPromptShown.value)
    }

    @Test
    fun theConfirmationWord_mustMatchExactly() {
        assertTrue(isStartFreshConfirmed("START FRESH"))
        assertTrue(isStartFreshConfirmed("  START FRESH "))
        assertFalse(isStartFreshConfirmed("start fresh"))
        assertFalse(isStartFreshConfirmed("START"))
        assertFalse(isStartFreshConfirmed(""))
    }

    @Test
    fun app_themeFollowsTheSetting() = runTest {
        val vm = app()
        settle()
        assertEquals(ThemeMode.DARK, vm.state.value.theme)

        vm.setTheme(ThemeMode.LIGHT)
        settle()
        assertEquals(ThemeMode.LIGHT, vm.state.value.theme)
    }

    @Test
    fun app_aDemoCreditFromConfig_appliesToTheNewProfile() = runTest {
        g.config.update(AppConfig(initialDemoCredit = Usd.parse("1000.00")))
        val vm = app()
        settle()

        g.session.startDemo()
        g.session.startDemo()
        settle()

        assertEquals(Usd.parse("1000.00"), (vm.state.value.stage as AppStage.SignedIn).profile.initialUsd)
        assertEquals(1, g.portfolio.profiles.all.size)
    }

    @Test
    fun sessionWork_savesALiveValuation_forTheSignedInProfile() = runTest {
        val profile = g.session.startDemo()
        g.sessionWork(backgroundScope).apply {
            start()
            start()
        }
        settle()

        g.feed.pushPrice("60000.00")
        settle()

        assertEquals(Usd.parse("10000.00"), g.valuations.saved[profile.id]?.totalUsd)
    }

    // Home

    @Test
    fun home_showsTheSeedWallet_thePriceDirection_andRecentTrades() = runTest {
        g.session.startDemo()
        val state = collecting(HomeViewModel(g.session, g.portfolio, g.valuations, g.feed, g.status).state)

        assertEquals(Usd.parse("10000.00"), state.value.summary?.total)
        assertEquals(Btc.ZERO, state.value.wallet?.btc)
        assertTrue(state.value.recent.isEmpty())
        assertFalse(state.value.loading)

        g.feed.pushPrice("60000.00")
        settle()
        g.feed.pushPrice("61000.00")
        settle()
        assertEquals(PriceMove.UP, state.value.move)
        g.feed.pushPrice("60500.00")
        settle()
        assertEquals(PriceMove.DOWN, state.value.move)

        buy("1000")
        g.feed.pushCandles("1.00", "2.00")
        settle()
        assertEquals(1, state.value.recent.size)
        assertEquals(listOf(1.0, 2.0), state.value.sparkline)
        assertEquals(ConnectionStatus.Live, state.value.status)
    }

    @Test
    fun home_whenNotLive_showsTheLastKnownValue() = runTest {
        val profile = g.session.startDemo()
        g.feed.pushPrice("60000.00")
        buy("1000")
        val state = collecting(HomeViewModel(g.session, g.portfolio, g.valuations, g.feed, g.status).state)
        assertNull("live: no last-known", state.value.lastKnown)

        g.connectivity.status.value = NetworkStatus.OFFLINE
        settle()

        assertEquals(ConnectionStatus.Offline, state.value.status)
        assertEquals(g.valuations.saved[profile.id], state.value.lastKnown)
        assertFalse("BTC is not priced while offline", state.value.summary!!.priced)
    }

    // Market

    @Test
    fun market_chartStates_loading_data_cached_andErrorWithRetry() = runTest {
        val vm = MarketViewModel(g.feed, g.status)
        val state = collecting(vm.state)
        assertEquals(ChartState.Loading, state.value.chart)

        g.feed.pushCandles("1.00", "2.00")
        settle()
        assertEquals(false, (state.value.chart as ChartState.Data).cached)

        g.connectivity.status.value = NetworkStatus.OFFLINE
        settle()
        assertEquals(true, (state.value.chart as ChartState.Data).cached)

        g.feed.candles.value = emptyList()
        settle()
        assertEquals(ChartState.Error, state.value.chart)

        vm.retry()
        assertEquals(1, g.feed.retries)
    }

    @Test
    fun market_showsThePriceAndTicker_andReconnectingIsStillLoading() = runTest {
        val state = collecting(MarketViewModel(g.feed, g.status).state)
        g.feed.pushPrice("65000.00")
        g.feed.streamState.value = StreamState.Reconnecting(1, g.clock.elapsed + 3_000)
        settle()

        assertEquals(Price.parse("65000.00"), state.value.price)
        assertEquals(ChartState.Loading, state.value.chart)
        assertEquals(ConnectionStatus.Reconnecting(3), state.value.status)
        advanceTimeBy(1_000)
        g.clock.advance(1_000)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals("the countdown ticks", ConnectionStatus.Reconnecting(2), state.value.status)
    }

    // Shell status for every screen

    @Test
    fun shell_mapsEveryStatus() = runTest {
        val state = collecting(ShellViewModel(g.status, g.session, g.integrity).status)
        g.feed.pushPrice("1.00")
        settle()
        assertEquals(ConnectionStatus.Live, state.value)

        g.feed.stale.value = true
        settle()
        assertEquals(ConnectionStatus.Stale, state.value)

        g.feed.rateLimit.value = RateLimitState.CoolingDown(1, 1_700_000_000_000, 1)
        g.feed.streamState.value = StreamState.Suspended(SuspendReason.RATE_LIMITED)
        settle()
        assertEquals(ConnectionStatus.Paused(1_700_000_000_000), state.value)

        g.feed.streamState.value = StreamState.Suspended(SuspendReason.RESTRICTED)
        settle()
        assertEquals(ConnectionStatus.Unavailable, state.value)
    }

    @Test
    fun shell_showsTheIntegrityLock_andAResetClearsIt() = runTest {
        g.session.startDemo()
        g.feed.pushPrice("50000.00")
        buy("1000")
        val profile = g.session.restore()!!
        val locked = collecting(ShellViewModel(g.status, g.session, g.integrity).integrityLocked)
        settle()
        assertFalse(locked.value)

        // A raw edit of the wallet row: the sign-in check finds it, and the order path refuses.
        val wallet = g.portfolio.store.wallets.getValue(profile.id)
        g.portfolio.store.tamperWallet(wallet.copy(usd = Usd.parse("99999.00")))
        g.integrity.verify(profile.id)
        settle()
        assertTrue(locked.value)
        val refused =
            g.placeOrder(PlaceOrderCommand(profile.id, "x", OrderRequest.Buy(Usd.parse("10")), g.feed.quote.value))
        assertEquals(OrderResult.Rejected(OrderError.IntegrityLocked), refused)

        val vm = PortfolioViewModel(g.session, g.portfolio, g.feed, g.config, g.status, g.integrity)
        collecting(vm.state)
        vm.openReset()
        vm.onResetTyped("RESET")
        settle()
        vm.confirmReset()
        settle()

        assertFalse(locked.value)
    }

    @Test
    fun sessionWork_checksTheLedgerAtSignIn() = runTest {
        g.sessionWork(backgroundScope).start()
        g.session.startDemo()
        val profile = g.session.restore()!!
        settle()

        assertEquals(IntegrityStatus.Ok, g.integrity.status(profile.id).first())
    }

    // Portfolio

    @Test
    fun portfolio_summarises_andResetNeedsTheTypedWord() = runTest {
        g.session.startDemo()
        g.feed.pushPrice("50000.00")
        buy("1000")
        val vm = PortfolioViewModel(g.session, g.portfolio, g.feed, g.config, g.status, g.integrity)
        val state = collecting(vm.state)

        assertEquals(Usd.parse("9000.00"), state.value.wallet?.usd)
        assertEquals(Usd.parse("10000.00"), state.value.initialUsd)
        assertEquals(Price.parse("50000.00"), state.value.summary?.averageEntry)
        assertTrue(state.value.resetEnabled)

        vm.openReset()
        vm.onResetTyped("reset")
        settle()
        vm.confirmReset()
        settle()
        assertEquals("lower case is not the word", 1, g.portfolio.store.trades.size)

        vm.onResetTyped("RESET")
        settle()
        vm.confirmReset()
        settle()

        assertNull(state.value.resetDialog)
        assertTrue(state.value.resetDone)
        assertEquals(Usd.parse("10000.00"), state.value.wallet?.usd)
        assertEquals(Btc.ZERO, state.value.wallet?.btc)
        assertTrue(g.portfolio.store.trades.isEmpty())
    }

    @Test
    fun portfolio_resetCanBeCancelled_andHiddenByConfig() = runTest {
        g.session.startDemo()
        g.config.update(AppConfig(enablePortfolioReset = false))
        val vm = PortfolioViewModel(g.session, g.portfolio, g.feed, g.config, g.status, g.integrity)
        val state = collecting(vm.state)
        assertFalse(state.value.resetEnabled)

        vm.openReset()
        settle()
        vm.dismissReset()
        settle()
        assertNull(state.value.resetDialog)
        vm.confirmReset()
        assertFalse(state.value.resetDone)
    }

    // History

    @Test
    fun history_groupsByDay_newestFirst_filtersBySide_andSelects() = runTest {
        g.session.startDemo()
        g.feed.pushPrice("50000.00")
        buy("1000", "a")
        val profile = g.session.restore()!!
        g.placeOrder(PlaceOrderCommand(profile.id, "b", OrderRequest.Sell(Btc.parse("0.01")), g.feed.quote.value))
        val vm = HistoryViewModel(g.session, g.portfolio, ZoneOffset.UTC)
        val state = collecting(vm.state)

        assertEquals(listOf("b", "a"), state.value.days.single().trades.map { it.id })

        vm.setFilter(HistoryFilter.BUY)
        settle()
        assertEquals(listOf("a"), state.value.days.single().trades.map { it.id })
        vm.setFilter(HistoryFilter.SELL)
        settle()
        assertEquals(Side.SELL, state.value.days.single().trades.single().side)

        vm.selectId("a")
        settle()
        assertEquals("a", state.value.selected?.id)
    }

    @Test
    fun history_isEmpty_withoutTrades() = runTest {
        g.session.startDemo()
        val state = collecting(HistoryViewModel(g.session, g.portfolio, ZoneOffset.UTC).state)

        assertTrue(state.value.empty)
    }
}
