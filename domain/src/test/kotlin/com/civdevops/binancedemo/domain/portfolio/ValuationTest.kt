package com.civdevops.binancedemo.domain.portfolio

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.trading.Wallet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValuationTest {

    private fun wallet(usd: String, btc: String) = Wallet("demo-1", Usd.parse(usd), Btc.parse(btc), 0)

    @Test
    fun total_isUsdPlusBtcValue_roundedDownToTheCent() {
        // 0.01533496 × 65210.45 = 999.9996423320 → 999.99
        assertEquals(Usd.parse("9999.99"), Valuation.totalUsd(wallet("9000.00", "0.01533496"), Price.parse("65210.45")))
    }

    @Test
    fun total_withoutBtc_isTheUsdBalance() {
        assertEquals(Usd.parse("10000.00"), Valuation.totalUsd(wallet("10000.00", "0"), Price.parse("65210.45")))
    }

    @Test
    fun total_exactProduct_isNotRounded() {
        // 0.5 × 60000.02 = 30000.01 exactly
        assertEquals(Usd.parse("30000.01"), Valuation.totalUsd(wallet("0.00", "0.5"), Price.parse("60000.02")))
    }

    @Test
    fun snapshot_isDue_whenNoneWasSaved() {
        assertTrue(Valuation.isSnapshotDue(lastSavedElapsed = null, nowElapsed = 5_000))
    }

    @Test
    fun snapshot_isDue_onlyAfterTheInterval() {
        assertFalse(
            Valuation.isSnapshotDue(
                lastSavedElapsed = 1_000,
                nowElapsed =
                    1_000 + VALUATION_SNAPSHOT_INTERVAL_MS - 1,
            ),
        )
        assertTrue(
            Valuation.isSnapshotDue(lastSavedElapsed = 1_000, nowElapsed = 1_000 + VALUATION_SNAPSHOT_INTERVAL_MS),
        )
    }

    @Test
    fun snapshot_isDue_whenTheMonotonicClockWentBackwards() {
        // A smaller elapsed value means a new boot; the old timestamp means nothing any more.
        assertTrue(Valuation.isSnapshotDue(lastSavedElapsed = 50_000, nowElapsed = 2_000))
    }
}
