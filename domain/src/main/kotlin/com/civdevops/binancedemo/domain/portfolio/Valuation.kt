package com.civdevops.binancedemo.domain.portfolio

import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Scales
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.floorTo
import com.civdevops.binancedemo.domain.trading.Wallet
import kotlinx.coroutines.flow.Flow

/** Minimum time between snapshots while the price is live (spec §8.2). */
const val VALUATION_SNAPSHOT_INTERVAL_MS = 10_000L

/**
 * The last known portfolio value (spec §8.2 `valuation_snapshot`), shown as "last known" on a cold
 * start before a live price arrives. [priceTime] is the quote's trade time; [savedAt] is server time.
 */
data class ValuationSnapshot(
    val profileId: String,
    val price: Price,
    val priceTime: Long,
    val totalUsd: Usd,
    val savedAt: Long,
)

interface ValuationRepository {
    fun observe(profileId: String): Flow<ValuationSnapshot?>

    suspend fun save(snapshot: ValuationSnapshot)
}

object Valuation {
    /**
     * `usd + btc × price`, with the BTC part rounded down to the cent: what selling everything would
     * actually pay (spec §3 #3), so the total never overstates the portfolio.
     */
    fun totalUsd(wallet: Wallet, price: Price): Usd =
        wallet.usd + Usd.of(wallet.btc.value.multiply(price.value).floorTo(Scales.USD))

    /** True when no snapshot was saved yet, or at least [intervalMs] has passed (monotonic time). */
    fun isSnapshotDue(
        lastSavedElapsed: Long?,
        nowElapsed: Long,
        intervalMs: Long = VALUATION_SNAPSHOT_INTERVAL_MS,
    ): Boolean {
        if (lastSavedElapsed == null || nowElapsed < lastSavedElapsed) return true
        return nowElapsed - lastSavedElapsed >= intervalMs
    }
}
