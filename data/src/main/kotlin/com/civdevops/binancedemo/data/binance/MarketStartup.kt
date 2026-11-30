package com.civdevops.binancedemo.data.binance

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Process start for the market (spec §7.4, §7.6): restore the clock sync and the rate-limit
 * cooldown first, then start the single stream. Nothing reaches Binance before the cooldown is known.
 * Starting is idempotent: the application and the splash may both ask for it.
 */
class MarketStartup(
    private val scope: CoroutineScope,
    private val gateway: BinanceGateway,
    private val rest: BinanceRestApi,
    private val stream: MarketStreamManager,
) {
    private val restored = scope.async(start = CoroutineStart.LAZY) {
        rest.restoreClock()
        gateway.restore()
        stream.start()
    }

    fun start() {
        restored.start()
    }

    /** Starts if needed and returns once the cooldown and clock are restored and the stream is started. */
    suspend fun awaitStarted() = restored.await()

    /** `ACTION_TIME_CHANGED` (spec §7.6). */
    fun onDeviceTimeChanged(): Job = scope.launch { rest.resyncClock() }
}
