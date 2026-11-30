package com.civdevops.binancedemo.data.binance

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Process start for the market (spec §7.4, §7.6): restore the clock sync and the rate-limit
 * cooldown first, then start the single stream. Nothing reaches Binance before the cooldown is known.
 */
class MarketStartup(
    private val scope: CoroutineScope,
    private val gateway: BinanceGateway,
    private val rest: BinanceRestApi,
    private val stream: MarketStreamManager,
) {
    fun start(): Job = scope.launch {
        rest.restoreClock()
        gateway.restore()
        stream.start()
    }

    /** `ACTION_TIME_CHANGED` (spec §7.6). */
    fun onDeviceTimeChanged(): Job = scope.launch { rest.resyncClock() }
}
