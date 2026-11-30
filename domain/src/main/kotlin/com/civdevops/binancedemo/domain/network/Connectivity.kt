package com.civdevops.binancedemo.domain.network

import kotlinx.coroutines.flow.StateFlow

/** The default network's transport (spec §7.7). A VPN is treated as a normal transport. */
enum class NetworkTransport { WIFI, CELLULAR, ETHERNET, VPN, OTHER, NONE }

/**
 * The device's default network (spec §7.7). [validated] means the system proved internet access;
 * [captivePortal] means a sign-in page is in the way.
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

/** Watches the default network. Losing it suspends the market stream at once (spec §7.7). */
interface ConnectivityMonitor {
    val status: StateFlow<NetworkStatus>
}

/** Whether the app has a started UI (`ProcessLifecycleOwner` on Android, spec §7.5). */
interface AppForeground {
    val foreground: StateFlow<Boolean>
}
