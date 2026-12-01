package com.civdevops.binancedemo.data.push

import com.civdevops.binancedemo.domain.push.PushService
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await

/**
 * FCM registration (spec §6.10) through the Firebase Installation ID, which replaces the deprecated
 * registration token in firebase-messaging 26. A thin adapter: automatic registration is off in the
 * manifest and turned on here only while `ENABLE_PUSH_NOTIFICATIONS` is on.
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

/** Builds without Firebase (spec §9.6): there is nothing to register with. */
class NoOpPushService : PushService {
    override suspend fun enable() = Unit

    override suspend fun disable() = Unit
}

/** The FCM installation id, kept on the device only: there is no backend (spec §6.10). */
fun interface PushRegistrationStore {
    suspend fun saveRegistrationId(id: String?)
}
