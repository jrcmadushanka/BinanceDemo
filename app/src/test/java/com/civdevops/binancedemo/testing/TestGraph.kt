package com.civdevops.binancedemo.testing

import com.civdevops.binancedemo.core.testing.fakes.FakeConnectivityMonitor
import com.civdevops.binancedemo.core.testing.fakes.FakeMarketFeed
import com.civdevops.binancedemo.core.testing.fakes.FakeStartupProbe
import com.civdevops.binancedemo.core.testing.fakes.InMemoryPortfolio
import com.civdevops.binancedemo.core.testing.fakes.InMemoryUiSettings
import com.civdevops.binancedemo.domain.auth.AccountAuth
import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import com.civdevops.binancedemo.domain.integrity.IntegrityMonitor
import com.civdevops.binancedemo.domain.portfolio.ValuationSnapshotter
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.startup.StartupCoordinator
import com.civdevops.binancedemo.domain.testing.FakeAuthRepository
import com.civdevops.binancedemo.domain.testing.FakeClock
import com.civdevops.binancedemo.domain.testing.FakeLocalStorage
import com.civdevops.binancedemo.domain.testing.InMemorySessionStore
import com.civdevops.binancedemo.domain.testing.InMemoryValuationRepository
import com.civdevops.binancedemo.domain.testing.SequentialIdGenerator
import com.civdevops.binancedemo.domain.time.ServerClock
import com.civdevops.binancedemo.domain.trading.MarketHaltTradingRules
import com.civdevops.binancedemo.domain.trading.PlaceMarketOrderUseCase
import com.civdevops.binancedemo.ui.common.ConnectionStatusSource
import com.civdevops.binancedemo.ui.common.SessionWork
import kotlinx.coroutines.CoroutineScope

/** The domain objects wired up with fakes, for ViewModel tests. */
class TestGraph {
    val clock = FakeClock()
    val feed = FakeMarketFeed(clock)
    val connectivity = FakeConnectivityMonitor()
    val portfolio = InMemoryPortfolio()
    val valuations = InMemoryValuationRepository()
    val config = StaticConfigRepository()
    val sessionStore = InMemorySessionStore()
    val auth = FakeAuthRepository()
    val session = SessionManager(sessionStore, portfolio.profiles, config, SequentialIdGenerator("u"), clock, auth)
    val accounts = AccountAuth(auth, session)
    val uiSettings = InMemoryUiSettings()
    val probe = FakeStartupProbe()
    val storage = FakeLocalStorage()
    val serverClock = ServerClock(clock, clock)
    val rules = MarketHaltTradingRules({ feed.halted.value })
    val integrity = IntegrityMonitor(portfolio, portfolio.store.sealer)
    val placeOrder =
        PlaceMarketOrderUseCase(
            portfolio.store,
            valuations,
            rules,
            serverClock,
            clock,
            portfolio.store.sealer,
            integrity,
        )
    val status = ConnectionStatusSource(feed, connectivity, clock)
    var marketRestored = 0

    val startup = StartupCoordinator(
        session = session,
        config = config,
        connectivity = connectivity,
        rateLimit = feed.rateLimit,
        restoreMarket = { marketRestored++ },
        probe = probe,
        storage = storage,
    )

    fun sessionWork(scope: CoroutineScope) =
        SessionWork(scope, session, portfolio, feed, ValuationSnapshotter(valuations, clock, serverClock), integrity)
}
