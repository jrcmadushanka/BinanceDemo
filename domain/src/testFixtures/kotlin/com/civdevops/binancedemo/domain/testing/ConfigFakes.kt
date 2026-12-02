package com.civdevops.binancedemo.domain.testing

import com.civdevops.binancedemo.domain.config.ConfigSource
import com.civdevops.binancedemo.domain.diagnostics.CrashReporter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Fake Remote Config without the SDK. [server] is what's published in the console and [cached] is
 * what the last successful fetch saved. When offline the fetch fails and nothing changes.
 */
class FakeConfigSource(
    var server: Map<String, String> = emptyMap(),
    var cached: Map<String, String> = emptyMap(),
    var online: Boolean = true,
) : ConfigSource {
    private val active = MutableStateFlow<Map<String, String>>(emptyMap())
    override val activated: StateFlow<Map<String, String>> = active

    var fetches = 0
        private set

    /** Makes the next fetch throw. */
    var throwOnFetch = false

    override suspend fun activateCached() {
        active.value = cached
    }

    override suspend fun fetchAndActivate() {
        fetches++
        if (throwOnFetch) error("fetch failed")
        if (!online) return
        cached = server
        active.value = server
    }
}

class RecordingCrashReporter : CrashReporter {
    val logs = mutableListOf<String>()
    val errors = mutableListOf<Throwable>()

    override fun log(message: String) {
        logs += message
    }

    override fun recordNonFatal(error: Throwable) {
        errors += error
    }
}
