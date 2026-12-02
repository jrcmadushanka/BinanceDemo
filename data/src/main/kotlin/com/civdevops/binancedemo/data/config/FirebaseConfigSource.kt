package com.civdevops.binancedemo.data.config

import com.civdevops.binancedemo.domain.config.ConfigSource
import com.google.firebase.remoteconfig.ConfigUpdate
import com.google.firebase.remoteconfig.ConfigUpdateListener
import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.FirebaseRemoteConfigException
import com.google.firebase.remoteconfig.FirebaseRemoteConfigSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

/**
 * Firebase Remote Config. It only exposes values that came from the server, the XML defaults and
 * validation are handled in `RemoteConfigRepository`. Real time updates get activated as soon as
 * they arrive, so changing a value in the console doesn't need an app restart.
 */
class FirebaseConfigSource(private val minimumFetchIntervalSeconds: Long) : ConfigSource {

    private val remoteConfig: FirebaseRemoteConfig get() = FirebaseRemoteConfig.getInstance()
    private val state = MutableStateFlow<Map<String, String>>(emptyMap())
    private val listening = MutableStateFlow(false)

    override val activated: StateFlow<Map<String, String>> = state.asStateFlow()

    override suspend fun activateCached() {
        val settings = FirebaseRemoteConfigSettings.Builder()
            .setMinimumFetchIntervalInSeconds(minimumFetchIntervalSeconds)
            .build()
        remoteConfig.setConfigSettingsAsync(settings).await()
        remoteConfig.activate().await()
        publish()
        listenForUpdates()
    }

    override suspend fun fetchAndActivate() {
        remoteConfig.fetchAndActivate().await()
        publish()
    }

    private fun publish() {
        state.value = remoteConfig.all
            .filterValues { it.source == FirebaseRemoteConfig.VALUE_SOURCE_REMOTE }
            .mapValues { it.value.asString() }
    }

    private fun listenForUpdates() {
        if (!listening.compareAndSet(expect = false, update = true)) return
        remoteConfig.addOnConfigUpdateListener(
            object : ConfigUpdateListener {
                override fun onUpdate(configUpdate: ConfigUpdate) {
                    remoteConfig.activate().addOnSuccessListener { publish() }
                }

                // If the real time connection fails we keep the current values and fetch again next
                // start.
                override fun onError(error: FirebaseRemoteConfigException) = Unit
            },
        )
    }
}
