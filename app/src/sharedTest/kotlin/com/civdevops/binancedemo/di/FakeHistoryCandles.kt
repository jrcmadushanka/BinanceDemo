package com.civdevops.binancedemo.di

import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.portfolio.HistoryCandleSource
import com.civdevops.binancedemo.domain.portfolio.HistoryCandles
import com.civdevops.binancedemo.domain.portfolio.HistoryRange

/**
 * Scripted klines for the portfolio history. By default it returns one closed candle at [close]
 * that covers the start of the range. [empty] makes it return nothing. Keeps track of every range
 * requested.
 */
class FakeHistoryCandles : HistoryCandleSource {
    @Volatile var close: String = "50000.00"

    @Volatile var empty: Boolean = false

    val requested: MutableList<HistoryRange> = java.util.Collections.synchronizedList(mutableListOf())

    override suspend fun load(range: HistoryRange, start: Long, now: Long): HistoryCandles {
        requested += range
        if (empty) return HistoryCandles(emptyList(), cachedOnly = true, updatedAt = null)
        val price = Price.parse(close)
        val candle = Candle(
            openTime = start,
            open = price,
            high = price,
            low = price,
            close = price,
            volume = decimal("1"),
            closeTime = start + range.interval.millis - 1,
            closed = true,
        )
        return HistoryCandles(listOf(candle), cachedOnly = false, updatedAt = now)
    }
}
