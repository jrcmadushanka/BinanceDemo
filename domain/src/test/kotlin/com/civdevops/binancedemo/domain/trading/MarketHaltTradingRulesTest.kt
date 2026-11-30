package com.civdevops.binancedemo.domain.trading

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class MarketHaltTradingRulesTest {

    @Test
    fun aHaltedMarket_isAddedToTheBaseRules() = runTest {
        var halted = false
        val base = StaticTradingRules(TradingRules(tradingEnabled = false))
        val rules = MarketHaltTradingRules({ halted }, base)

        assertEquals(TradingRules(tradingEnabled = false, marketHalted = false), rules.current())
        halted = true
        assertEquals(TradingRules(tradingEnabled = false, marketHalted = true), rules.current())
    }

    @Test
    fun aHaltFromTheBase_isNeverCleared() = runTest {
        val rules = MarketHaltTradingRules({ false }, StaticTradingRules(TradingRules(marketHalted = true)))

        assertEquals(true, rules.current().marketHalted)
    }
}
