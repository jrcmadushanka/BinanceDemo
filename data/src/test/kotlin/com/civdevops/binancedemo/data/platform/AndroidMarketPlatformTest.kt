package com.civdevops.binancedemo.data.platform

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import com.civdevops.binancedemo.domain.network.NetworkStatus
import com.civdevops.binancedemo.domain.network.NetworkTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
class AndroidMarketPlatformTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    private fun capabilities(vararg capabilities: Int, transports: List<Int> = emptyList()): NetworkCapabilities {
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).clearCapabilities()
        capabilities.forEach { shadowOf(caps).addCapability(it) }
        transports.forEach { shadowOf(caps).addTransportType(it) }
        return caps
    }

    @Test
    fun capabilities_mapToTheNetworkStatus() {
        val wifi = capabilities(
            NetworkCapabilities.NET_CAPABILITY_INTERNET,
            NetworkCapabilities.NET_CAPABILITY_VALIDATED,
            NetworkCapabilities.NET_CAPABILITY_NOT_METERED,
            transports = listOf(NetworkCapabilities.TRANSPORT_WIFI),
        )
        assertEquals(NetworkStatus(true, true, false, false, NetworkTransport.WIFI), wifi.toNetworkStatus())

        val portal = capabilities(
            NetworkCapabilities.NET_CAPABILITY_INTERNET,
            NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL,
            transports = listOf(NetworkCapabilities.TRANSPORT_CELLULAR),
        )
        assertEquals(NetworkStatus(true, false, true, true, NetworkTransport.CELLULAR), portal.toNetworkStatus())

        val vpn = capabilities(
            NetworkCapabilities.NET_CAPABILITY_VALIDATED,
            transports = listOf(NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.TRANSPORT_WIFI),
        )
        assertEquals(NetworkTransport.VPN, vpn.toNetworkStatus().transport)
        assertTrue("a VPN is a normal transport", vpn.toNetworkStatus().validated)

        val ethernet = capabilities(transports = listOf(NetworkCapabilities.TRANSPORT_ETHERNET))
        assertEquals(NetworkTransport.ETHERNET, ethernet.toNetworkStatus().transport)
        assertEquals(NetworkTransport.OTHER, capabilities().toNetworkStatus().transport)
    }

    @Test
    fun theMonitor_followsTheDefaultNetworkCallback() = runTest {
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val live = AndroidConnectivityMonitor(context, scope)
        val callback = shadowOf(manager).networkCallbacks.last()
        val network = ShadowNetwork.newInstance(1)

        callback.onCapabilitiesChanged(
            network,
            capabilities(
                NetworkCapabilities.NET_CAPABILITY_INTERNET,
                NetworkCapabilities.NET_CAPABILITY_VALIDATED,
                transports = listOf(NetworkCapabilities.TRANSPORT_WIFI),
            ),
        )
        assertTrue(live.status.value.validated)

        callback.onLost(network)
        assertEquals(NetworkStatus.OFFLINE, live.status.value)

        scope.cancel()
        assertTrue("unregistered on cancel", shadowOf(manager).networkCallbacks.none { it === callback })
    }

    @Test
    fun foreground_isTheProcessLifecycleAtLeastStarted() = runTest {
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle get() = registry
        }
        val foreground =
            LifecycleAppForeground(owner.lifecycle, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        assertFalse(foreground.foreground.value)

        owner.registry.currentState = Lifecycle.State.RESUMED
        assertTrue(foreground.foreground.value)

        owner.registry.currentState = Lifecycle.State.CREATED
        assertFalse(foreground.foreground.value)
    }

    @Test
    fun timeChanges_areReported_otherActionsAreNot() {
        var changes = 0
        val receiver = TimeChangeObserver(context).register { changes++ }

        context.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
        receiver.onReceive(context, Intent(Intent.ACTION_TIMEZONE_CHANGED))

        assertEquals(1, changes)
    }
}
