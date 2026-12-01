package com.civdevops.binancedemo.ui.common

import com.civdevops.binancedemo.data.di.ApplicationScope
import com.civdevops.binancedemo.domain.integrity.IntegrityMonitor
import com.civdevops.binancedemo.domain.market.ConnectionStatus
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.market.StreamState
import com.civdevops.binancedemo.domain.network.ConnectivityMonitor
import com.civdevops.binancedemo.domain.portfolio.ValuationSnapshotter
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.trading.PortfolioRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The status chip value for every screen (spec §10), refreshed each second for "Reconnecting in Ns". */
@Singleton
class ConnectionStatusSource @Inject constructor(
    private val market: MarketRepository,
    private val connectivity: ConnectivityMonitor,
    private val elapsed: ElapsedClock,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val status: Flow<ConnectionStatus> = combine(
        market.streamState,
        market.stale,
        market.rateLimit,
        connectivity.status,
        // Ticks only while reconnecting, for the "Reconnecting in Ns" countdown; otherwise idle.
        market.streamState.flatMapLatest { if (it is StreamState.Reconnecting) ticker() else flowOf(Unit) },
    ) { stream, stale, rateLimit, network, _ ->
        ConnectionStatus.from(stream, stale, rateLimit, network, elapsed.elapsedMillis())
    }.distinctUntilChanged()

    private fun ticker(): Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(TICK_MS)
        }
    }

    private companion object {
        const val TICK_MS = 1_000L
    }
}

/**
 * Work that lives as long as a profile is signed in (spec §6.2): the 10 s valuation snapshot, and the
 * full ledger integrity check in the background at sign-in (spec §9.4). Signing out or switching
 * profile cancels it. Starting is idempotent.
 */
@Singleton
class SessionWork @Inject constructor(
    @param:ApplicationScope private val scope: CoroutineScope,
    private val session: SessionManager,
    private val portfolio: PortfolioRepository,
    private val market: MarketRepository,
    private val snapshotter: ValuationSnapshotter,
    private val integrity: IntegrityMonitor,
) {
    private val started = MutableStateFlow(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        if (!started.compareAndSet(expect = false, update = true)) return
        scope.launch {
            session.activeProfile.map { it?.id }.distinctUntilChanged().collectLatest { id ->
                if (id != null) {
                    coroutineScope {
                        launch { integrity.verify(id) }
                        snapshotter.track(id, portfolio.observeWallet(id), market.quote, market.stale)
                    }
                }
            }
        }
    }
}
