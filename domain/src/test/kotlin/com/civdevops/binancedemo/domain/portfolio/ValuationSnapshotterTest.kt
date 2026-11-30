package com.civdevops.binancedemo.domain.portfolio

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.testing.InMemoryValuationRepository
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.trading.Quote
import com.civdevops.binancedemo.domain.trading.Wallet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ValuationSnapshotterTest {

    private val repo = InMemoryValuationRepository()
    private val wallet = MutableStateFlow<Wallet?>(Wallet("p", Usd.parse("9000.00"), Btc.parse("0.02"), 1))
    private val quote = MutableStateFlow<Quote?>(null)
    private val stale = MutableStateFlow(false)
    private var now = 0L

    private fun TestScope.track() {
        val snapshotter = ValuationSnapshotter(repo, ElapsedClock { now }, { 1_700_000_000_000L + now })
        backgroundScope.launch { snapshotter.track("p", wallet, quote, stale) }
        runCurrent()
    }

    private fun quoteAt(price: String, at: Long) = Quote(Price.parse(price), at, 77, at)

    @Test
    fun aLiveQuote_savesASnapshot_atMostEveryTenSeconds() = runTest {
        track()
        assertNull("no price yet", repo.saved["p"])

        quote.value = quoteAt("60000.00", 0)
        runCurrent()
        assertEquals(Usd.parse("10200.00"), repo.saved["p"]?.totalUsd)
        assertEquals(77L, repo.saved["p"]?.priceTime)

        now = 9_999
        quote.value = quoteAt("65000.00", now)
        runCurrent()
        assertEquals("throttled", Usd.parse("10200.00"), repo.saved["p"]?.totalUsd)

        now = 10_000
        quote.value = quoteAt("65000.00", now)
        runCurrent()
        assertEquals(Usd.parse("10300.00"), repo.saved["p"]?.totalUsd)
        assertEquals(1_700_000_010_000L, repo.saved["p"]?.savedAt)
    }

    @Test
    fun aStaleQuote_orNoWallet_isNeverSaved() = runTest {
        stale.value = true
        track()
        quote.value = quoteAt("60000.00", 0)
        runCurrent()
        assertNull(repo.saved["p"])

        stale.value = false
        wallet.value = null
        runCurrent()
        assertNull(repo.saved["p"])
    }

    @Test
    fun aFailedSave_doesNotStopTracking() = runTest {
        repo.failSave = true
        track()
        quote.value = quoteAt("60000.00", 0)
        runCurrent()

        repo.failSave = false
        now = 1
        quote.value = quoteAt("60000.00", 1)
        runCurrent()

        assertEquals("retried on the next tick", Usd.parse("10200.00"), repo.saved["p"]?.totalUsd)
    }
}
