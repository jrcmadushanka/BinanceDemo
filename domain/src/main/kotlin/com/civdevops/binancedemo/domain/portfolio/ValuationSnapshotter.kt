package com.civdevops.binancedemo.domain.portfolio

import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.WallClock
import com.civdevops.binancedemo.domain.trading.Quote
import com.civdevops.binancedemo.domain.trading.Wallet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Saves the portfolio value every [VALUATION_SNAPSHOT_INTERVAL_MS] while the price is live, so a
 * cold start has a "last known" value to show before the first quote.
 */
class ValuationSnapshotter(
    private val repository: ValuationRepository,
    private val elapsed: ElapsedClock,
    private val serverClock: WallClock,
) {
    /** Runs until it's cancelled (sign out does that). */
    suspend fun track(profileId: String, wallet: Flow<Wallet?>, quote: Flow<Quote?>, stale: Flow<Boolean>) {
        var lastSaved: Long? = null
        combine(wallet, quote, stale) { w, q, s -> Triple(w, q, s) }.collect { (w, q, isStale) ->
            val now = elapsed.elapsedMillis()
            val live = w != null && q != null && !isStale
            if (live && Valuation.isSnapshotDue(lastSaved, now) && save(profileId, checkNotNull(w), checkNotNull(q))) {
                lastSaved = now
            }
        }
    }

    private suspend fun save(profileId: String, wallet: Wallet, quote: Quote): Boolean = try {
        val total = Valuation.totalUsd(wallet, quote.price)
        repository.save(ValuationSnapshot(profileId, quote.price, quote.tradeTime, total, serverClock.nowMillis()))
        true
    } catch (e: CancellationException) {
        throw e
    } catch (
        @Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception,
    ) {
        // Not a big deal if this fails, we just try again on the next tick.
        false
    }
}
