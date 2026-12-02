package com.civdevops.binancedemo.domain.network

import kotlinx.coroutines.flow.StateFlow

/** Transport of the default network. VPN counts as a normal network. */
enum class NetworkTransport { WIFI, CELLULAR, ETHERNET, VPN, OTHER, NONE }

/**
 * The default network. [validated] means Android confirmed internet works, [captivePortal] means
 * there's a login page in the way (hotel wifi etc).
 */
data class NetworkStatus(
    val available: Boolean,
    val validated: Boolean,
    val captivePortal: Boolean,
    val metered: Boolean,
    val transport: NetworkTransport,
) {
    companion object {
        val OFFLINE = NetworkStatus(
            available = false,
            validated = false,
            captivePortal = false,
            metered = false,
            transport = NetworkTransport.NONE,
        )
    }
}

/** Watches the default network. When it's lost the market stream stops straight away. */
interface ConnectivityMonitor {
    val status: StateFlow<NetworkStatus>
}

/** Whether the app UI is started (uses `ProcessLifecycleOwner` on Android). */
interface AppForeground {
    val foreground: StateFlow<Boolean>
}
