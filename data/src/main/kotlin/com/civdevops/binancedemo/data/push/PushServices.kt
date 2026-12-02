package com.civdevops.binancedemo.data.push

import com.civdevops.binancedemo.domain.push.PushService
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await

/**
 * FCM registration using the Firebase Installation ID (the old registration token is deprecated in
 * firebase-messaging 26). Auto registration is turned off in the manifest and we only turn it on
 * here while `ENABLE_PUSH_NOTIFICATIONS` is on.
 */
class FcmPushService(private val registrations: PushRegistrationStore) : PushService {
    private val messaging: FirebaseMessaging get() = FirebaseMessaging.getInstance()

    override suspend fun enable() {
        messaging.isAutoInitEnabled = true
        messaging.register().await()
        PushService.TOPICS.forEach { messaging.subscribeToTopic(it).await() }
    }

    override suspend fun disable() {
        messaging.isAutoInitEnabled = false
        PushService.TOPICS.forEach { messaging.unsubscribeFromTopic(it).await() }
        messaging.unregister().await()
        registrations.saveRegistrationId(null)
    }
}

/** No Firebase in the build, so nothing to register with. */
class NoOpPushService : PushService {
    override suspend fun enable() = Unit

    override suspend fun disable() = Unit
}

/** FCM installation id, only kept on the device since we have no backend. */
fun interface PushRegistrationStore {
    suspend fun saveRegistrationId(id: String?)
}
