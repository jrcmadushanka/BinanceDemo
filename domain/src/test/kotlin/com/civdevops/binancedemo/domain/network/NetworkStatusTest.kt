package com.civdevops.binancedemo.domain.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NetworkStatusTest {

    @Test
    fun offline_hasNoNetworkAtAll() {
        val offline = NetworkStatus.OFFLINE

        assertFalse(offline.available)
        assertFalse(offline.validated)
        assertFalse(offline.captivePortal)
        assertFalse(offline.metered)
        assertEquals(NetworkTransport.NONE, offline.transport)
    }

    @Test
    fun aCaptivePortal_isAvailableButNotValidated() {
        val portal = NetworkStatus(
            available = true,
            validated = false,
            captivePortal = true,
            metered = false,
            transport = NetworkTransport.WIFI,
        )

        val fromOffline = NetworkStatus.OFFLINE.copy(
            available = true,
            captivePortal = true,
            transport = NetworkTransport.WIFI,
        )
        assertEquals(portal, fromOffline)
        assertEquals(6, NetworkTransport.entries.size)
    }
}
