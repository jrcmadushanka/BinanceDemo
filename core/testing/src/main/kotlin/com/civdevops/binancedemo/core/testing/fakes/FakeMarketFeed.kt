package com.civdevops.binancedemo.core.testing.fakes

import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.MarketRepository
import com.civdevops.binancedemo.domain.market.StreamState
import com.civdevops.binancedemo.domain.market.Ticker24h
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.network.AppForeground
import com.civdevops.binancedemo.domain.network.ConnectivityMonitor
import com.civdevops.binancedemo.domain.network.NetworkStatus
import com.civdevops.binancedemo.domain.network.NetworkTransport
import com.civdevops.binancedemo.domain.startup.ProbeResult
import com.civdevops.binancedemo.domain.startup.StartupProbe
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.trading.Quote
import kotlinx.coroutines.flow.MutableStateFlow

/** Market feed that the test controls. It only exists in test code, real users never see fake prices. */
class FakeMarketFeed(private val elapsed: ElapsedClock) : MarketRepository {
    override val quote = MutableStateFlow<Quote?>(null)
    override val candles = MutableStateFlow<List<Candle>>(emptyList())
    override val ticker = MutableStateFlow<Ticker24h?>(null)
    override val streamState = MutableStateFlow<StreamState>(StreamState.Live)
    override val stale = MutableStateFlow(false)
    override val halted = MutableStateFlow(false)
    override val rateLimit = MutableStateFlow<RateLimitState>(RateLimitState.Open)

    var retries = 0
        private set

    private var nextAggId = 1L

    override fun retry() {
        retries++
    }

    /** Pushes a fresh live price stamped with the current monotonic time. */
    fun pushPrice(price: String) {
        stale.value = false
        streamState.value = StreamState.Live
        quote.value = Quote(Price.parse(price), nextAggId++, TRADE_TIME, elapsed.elapsedMillis())
    }

    /** Pushes a quote older than the stale timeout and sets the stale flag like the stream would. */
    fun pushStaleQuote(price: String, ageMs: Long = STALE_AGE_MS) {
        quote.value = Quote(Price.parse(price), nextAggId++, TRADE_TIME, elapsed.elapsedMillis() - ageMs)
        stale.value = true
    }

    fun pushCandles(vararg closes: String, startOpenTime: Long = FIRST_OPEN_TIME) {
        candles.value = closes.mapIndexed { index, close ->
            val price = Price.parse(close)
            val open = startOpenTime + index * MINUTE
            Candle(open, price, price, price, price, decimal("1"), open + MINUTE - 1, true)
        }
    }

    private companion object {
        const val TRADE_TIME = 1_764_500_000_000L
        const val FIRST_OPEN_TIME = 1_764_499_000_000L
        const val STALE_AGE_MS = 10_000L
        const val MINUTE = 60_000L
    }
}

val VALIDATED_NETWORK = NetworkStatus(true, true, false, false, NetworkTransport.WIFI)

class FakeConnectivityMonitor(initial: NetworkStatus = VALIDATED_NETWORK) : ConnectivityMonitor {
    override val status = MutableStateFlow(initial)
}

class FakeAppForeground(initial: Boolean = true) : AppForeground {
    override val foreground = MutableStateFlow(initial)
}

/** Scripted splash probe. */
class FakeStartupProbe(var result: ProbeResult = ProbeResult.Ok) : StartupProbe {
    var calls = 0
        private set

    override suspend fun probe(): ProbeResult {
        calls++
        return result
    }
}
