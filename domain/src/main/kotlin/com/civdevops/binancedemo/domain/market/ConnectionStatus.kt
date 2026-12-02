package com.civdevops.binancedemo.domain.market

import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.network.NetworkStatus

/** The connection status chip. Every screen shows the same value. */
sealed interface ConnectionStatus {
    data object Live : ConnectionStatus

    data object Connecting : ConnectionStatus

    data class Reconnecting(val inSeconds: Long) : ConnectionStatus

    data object Offline : ConnectionStatus

    /** Rate limited or banned. [untilWall] is null while we wait for the probe. */
    data class Paused(val untilWall: Long?) : ConnectionStatus

    data object Stale : ConnectionStatus

    /** 451/403 or a TLS error, Binance isn't reachable from this network. */
    data object Unavailable : ConnectionStatus

    val isLive: Boolean get() = this == Live

    companion object {
        private const val MILLIS_PER_SECOND = 1_000L

        /**
         * Priority order: no network = Offline, blocked session = Unavailable, healthy socket =
         * Live (even if REST is cooling down, the socket stays open), cooldown = Paused, live
         * socket but old quote = Stale, otherwise whatever the stream says.
         */
        fun from(
            stream: StreamState,
            stale: Boolean,
            rateLimit: RateLimitState,
            network: NetworkStatus,
            nowElapsed: Long,
        ): ConnectionStatus {
            val suspendReason = (stream as? StreamState.Suspended)?.reason
            return when {
                !network.validated || suspendReason == SuspendReason.OFFLINE -> Offline
                suspendReason == SuspendReason.RESTRICTED || suspendReason == SuspendReason.SECURITY -> Unavailable
                stream == StreamState.Live && !stale -> Live
                rateLimit != RateLimitState.Open -> Paused(untilWall(rateLimit))
                stream == StreamState.Live -> Stale
                stream is StreamState.Reconnecting -> Reconnecting(secondsUntil(stream.nextAttemptElapsed, nowElapsed))
                else -> Connecting
            }
        }

        private fun untilWall(state: RateLimitState): Long? = when (state) {
            is RateLimitState.CoolingDown -> state.untilWall
            is RateLimitState.Banned -> state.untilWall
            else -> null
        }

        /** Rounded up to whole seconds, never below zero. */
        private fun secondsUntil(atElapsed: Long, nowElapsed: Long): Long =
            ((atElapsed - nowElapsed).coerceAtLeast(0) + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND
    }
}
