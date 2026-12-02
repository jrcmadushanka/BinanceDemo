package com.civdevops.binancedemo.data.binance

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Starts the market side of the app. First restore the clock sync and the rate limit cooldown, then
 * start the stream, so nothing goes to Binance before we know about the cooldown. Safe to call more
 * than once (both the app and the splash call it).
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

    /** Starts if needed and returns once the cooldown and clock are restored and the stream has started. */
    suspend fun awaitStarted() = restored.await()

    /** Called on `ACTION_TIME_CHANGED`. */
    fun onDeviceTimeChanged(): Job = scope.launch { rest.resyncClock() }
}
