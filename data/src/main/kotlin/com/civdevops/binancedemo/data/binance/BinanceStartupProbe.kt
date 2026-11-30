package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.domain.startup.ProbeResult
import com.civdevops.binancedemo.domain.startup.StartupProbe

/** The splash probe: one `/api/v3/time` through the gateway (it also syncs the clock), classified (spec §6.1). */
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

            // DNS, timeouts, 5xx, 4xx and unparseable bodies all mean "can't reach market data".
            BinanceError.Unreachable, BinanceError.InvalidResponse, is BinanceError.ClientError,
            is BinanceError.ServerError,
            -> ProbeResult.Unreachable
        }
    }
}
