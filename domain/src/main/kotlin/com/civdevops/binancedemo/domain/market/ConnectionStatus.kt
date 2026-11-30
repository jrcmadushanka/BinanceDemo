package com.civdevops.binancedemo.domain.market

import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.network.NetworkStatus

/** The status chip (spec §10), one value for every screen. */
sealed interface ConnectionStatus {
    data object Live : ConnectionStatus

    data object Connecting : ConnectionStatus

    data class Reconnecting(val inSeconds: Long) : ConnectionStatus

    data object Offline : ConnectionStatus

    /** Rate-limited or banned. [untilWall] is null while the single probe is pending. */
    data class Paused(val untilWall: Long?) : ConnectionStatus

    data object Stale : ConnectionStatus

    /** 451/403 or a TLS failure: market data is not available on this network. */
    data object Unavailable : ConnectionStatus

    val isLive: Boolean get() = this == Live

    companion object {
        private const val MILLIS_PER_SECOND = 1_000L

        /**
         * Precedence: no validated network → Offline; a session block → Unavailable; a healthy live
         * socket → Live, even during a REST cooldown (the socket stays open, spec §7.4); a cooldown →
         * Paused; a live socket with a stale quote → Stale; otherwise the stream's own state.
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

        /** Whole seconds, rounded up, never negative. */
        private fun secondsUntil(atElapsed: Long, nowElapsed: Long): Long =
            ((atElapsed - nowElapsed).coerceAtLeast(0) + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND
    }
}
