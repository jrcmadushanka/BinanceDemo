package com.civdevops.binancedemo.domain.market

import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.network.NetworkStatus
import com.civdevops.binancedemo.domain.network.NetworkTransport
import org.junit.Assert.assertEquals
import org.junit.Test

/** Spec §10 status chip values. */
class ConnectionStatusTest {

    private val online = NetworkStatus(true, true, false, false, NetworkTransport.WIFI)
    private val open = RateLimitState.Open
    private val cooling = RateLimitState.CoolingDown(
        untilElapsed = 9_000,
        untilWall = 1_700_000_060_000,
        durationMs = 60_000,
    )

    private fun status(
        stream: StreamState = StreamState.Live,
        stale: Boolean = false,
        rateLimit: RateLimitState = open,
        network: NetworkStatus = online,
        now: Long = 1_000,
    ) = ConnectionStatus.from(stream, stale, rateLimit, network, now)

    @Test
    fun live() {
        assertEquals(ConnectionStatus.Live, status())
    }

    @Test
    fun aStaleQuote_onALiveSocket_isPriceStale() {
        assertEquals(ConnectionStatus.Stale, status(stale = true))
    }

    @Test
    fun noValidatedNetwork_isOffline_whateverTheSocketSays() {
        assertEquals(ConnectionStatus.Offline, status(network = NetworkStatus.OFFLINE))
        assertEquals(ConnectionStatus.Offline, status(network = online.copy(validated = false, captivePortal = true)))
        assertEquals(ConnectionStatus.Offline, status(stream = StreamState.Suspended(SuspendReason.OFFLINE)))
    }

    @Test
    fun aRestrictedOrInsecureConnection_isUnavailable() {
        assertEquals(ConnectionStatus.Unavailable, status(stream = StreamState.Suspended(SuspendReason.RESTRICTED)))
        assertEquals(ConnectionStatus.Unavailable, status(stream = StreamState.Suspended(SuspendReason.SECURITY)))
    }

    @Test
    fun aCooldown_isPausedUntilItsEnd_unlessTheOpenSocketIsStillHealthy() {
        assertEquals(ConnectionStatus.Live, status(rateLimit = cooling))
        assertEquals(
            ConnectionStatus.Paused(1_700_000_060_000),
            status(stream = StreamState.Suspended(SuspendReason.RATE_LIMITED), rateLimit = cooling),
        )
        assertEquals(
            ConnectionStatus.Paused(1_700_000_060_000),
            status(stream = StreamState.Live, stale = true, rateLimit = RateLimitState.Banned(1, 1_700_000_060_000, 1)),
        )
        assertEquals(
            "waiting for the probe: no deadline",
            ConnectionStatus.Paused(null),
            status(
                stream = StreamState.Suspended(SuspendReason.BANNED),
                rateLimit = RateLimitState.ProbeRequired(1, true, false),
            ),
        )
    }

    @Test
    fun reconnecting_countsWholeSecondsUp() {
        assertEquals(
            ConnectionStatus.Reconnecting(3),
            status(stream = StreamState.Reconnecting(2, nextAttemptElapsed = 3_500)),
        )
        assertEquals(
            ConnectionStatus.Reconnecting(0),
            status(stream = StreamState.Reconnecting(2, nextAttemptElapsed = 500)),
        )
    }

    @Test
    fun startingOrInTheBackground_isConnecting() {
        assertEquals(ConnectionStatus.Connecting, status(stream = StreamState.Idle))
        assertEquals(ConnectionStatus.Connecting, status(stream = StreamState.Connecting))
        assertEquals(ConnectionStatus.Connecting, status(stream = StreamState.Suspended(SuspendReason.BACKGROUND)))
    }

    @Test
    fun onlyLive_isTradeable() {
        assertEquals(listOf(true, false), listOf(ConnectionStatus.Live, ConnectionStatus.Stale).map { it.isLive })
    }
}
