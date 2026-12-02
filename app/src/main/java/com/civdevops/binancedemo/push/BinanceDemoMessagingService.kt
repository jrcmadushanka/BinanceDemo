package com.civdevops.binancedemo.push

import android.content.pm.ApplicationInfo
import android.util.Log
import com.civdevops.binancedemo.data.di.ApplicationScope
import com.civdevops.binancedemo.data.push.PushRegistrationStore
import com.civdevops.binancedemo.domain.push.PushPayloads
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * FCM service. A message only ever turns into a notification, it can't trade or change a balance.
 * The installation id stays on the device (we have no backend) and is only logged in debug builds
 * so we can target a test device. Not exported, FCM delivers through its own receiver.
 */
@AndroidEntryPoint
class BinanceDemoMessagingService : FirebaseMessagingService() {

    @Inject lateinit var notifications: NotificationPoster

    @Inject lateinit var registrations: PushRegistrationStore

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onRegistered(installationId: String) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            Log.d(TAG, "FCM installation id (debug build only): $installationId")
        }
        scope.launch { registrations.saveRegistrationId(installationId) }
    }

    override fun onUnregistered(installationId: String) {
        scope.launch { registrations.saveRegistrationId(null) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val notification = message.notification
        PushPayloads.parse(message.data, notification?.title, notification?.body)?.let(notifications::post)
    }

    private companion object {
        const val TAG = "BinanceDemoFcm"
    }
}
