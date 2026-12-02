package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.domain.startup.ProbeResult
import com.civdevops.binancedemo.domain.startup.StartupProbe

/** Splash screen check: one `/api/v3/time` call through the gateway (also syncs the clock). */
class BinanceStartupProbe(private val rest: BinanceRestApi) : StartupProbe {
    override suspend fun probe(): ProbeResult = when (val result = rest.syncServerTime()) {
        is BinanceResult.Success -> ProbeResult.Ok
        is BinanceResult.Failure -> classify(result.error)
    }

    companion object {
        fun classify(error: BinanceError): ProbeResult = when (error) {
            is BinanceError.RateLimited -> ProbeResult.RateLimited(error.untilWall)

            is BinanceError.Banned -> ProbeResult.RateLimited(error.untilWall)

            is BinanceError.Restricted -> ProbeResult.Restricted

            BinanceError.SecurityError -> ProbeResult.TlsFailure

            BinanceError.Offline -> ProbeResult.NoInternet

            // DNS, timeouts, 5xx, 4xx and bad bodies all just mean "can't reach market data".
            BinanceError.Unreachable, BinanceError.InvalidResponse, is BinanceError.ClientError,
            is BinanceError.ServerError,
            -> ProbeResult.Unreachable
        }
    }
}
