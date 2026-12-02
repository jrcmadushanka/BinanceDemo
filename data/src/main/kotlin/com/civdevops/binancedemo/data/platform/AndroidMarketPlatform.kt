package com.civdevops.binancedemo.data.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import com.civdevops.binancedemo.domain.network.AppForeground
import com.civdevops.binancedemo.domain.network.ConnectivityMonitor
import com.civdevops.binancedemo.domain.network.NetworkStatus
import com.civdevops.binancedemo.domain.network.NetworkTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Maps the default network's capabilities. VPN counts as a normal network. */
internal fun NetworkCapabilities.toNetworkStatus(): NetworkStatus = NetworkStatus(
    available = hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
    validated = hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
    captivePortal = hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
    metered = !hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
    transport = when {
        hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NetworkTransport.VPN
        hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkTransport.WIFI
        hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkTransport.CELLULAR
        hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkTransport.ETHERNET
        else -> NetworkTransport.OTHER
    },
)

/**
 * `registerDefaultNetworkCallback` as a [StateFlow]. Losing the network is reported right away so
 * the stream stops without waiting for the socket to time out.
 */
class AndroidConnectivityMonitor(context: Context, scope: CoroutineScope) : ConnectivityMonitor {
    private val manager = checkNotNull(context.getSystemService(ConnectivityManager::class.java))

    override val status: StateFlow<NetworkStatus> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(capabilities.toNetworkStatus())
            }

            override fun onLost(network: Network) {
                trySend(NetworkStatus.OFFLINE)
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, current())

    private fun current(): NetworkStatus =
        manager.activeNetwork?.let { manager.getNetworkCapabilities(it) }?.toNetworkStatus() ?: NetworkStatus.OFFLINE
}

/** In the foreground means the process lifecycle is at least STARTED (`ProcessLifecycleOwner`). */
class LifecycleAppForeground(lifecycle: Lifecycle, scope: CoroutineScope) : AppForeground {
    override val foreground: StateFlow<Boolean> = lifecycle.currentStateFlow
        .map { it.isAtLeast(Lifecycle.State.STARTED) }
        .stateIn(scope, SharingStarted.Eagerly, lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
}

/**
 * Calls [onChange] when the device clock is changed (`ACTION_TIME_CHANGED`). It's a system
 * broadcast so a non exported receiver still gets it.
 */
class TimeChangeObserver(private val context: Context) {
    fun register(onChange: () -> Unit): BroadcastReceiver {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_TIME_CHANGED) onChange()
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_TIME_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        return receiver
    }
}
