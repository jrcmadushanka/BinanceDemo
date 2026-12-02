package com.civdevops.binancedemo.domain.portfolio

import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Scales
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.floorTo
import com.civdevops.binancedemo.domain.trading.Wallet
import kotlinx.coroutines.flow.Flow

/** How often we save a snapshot while the price is live. */
const val VALUATION_SNAPSHOT_INTERVAL_MS = 10_000L

/**
 * Last known portfolio value. Shown on a cold start until a live price comes in. [priceTime] is the
 * quote's trade time and [savedAt] is server time.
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
     * `usd + btc × price`, with the BTC part rounded down to the cent. That's what you'd actually
     * get if you sold everything, so we never show more than the portfolio is worth.
     */
    fun totalUsd(wallet: Wallet, price: Price): Usd =
        wallet.usd + Usd.of(wallet.btc.value.multiply(price.value).floorTo(Scales.USD))

    /** True if nothing was saved yet or at least [intervalMs] has passed (monotonic time). */
    fun isSnapshotDue(
        lastSavedElapsed: Long?,
        nowElapsed: Long,
        intervalMs: Long = VALUATION_SNAPSHOT_INTERVAL_MS,
    ): Boolean {
        if (lastSavedElapsed == null || nowElapsed < lastSavedElapsed) return true
        return nowElapsed - lastSavedElapsed >= intervalMs
    }
}
