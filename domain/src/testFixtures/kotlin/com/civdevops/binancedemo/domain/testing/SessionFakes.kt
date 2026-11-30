package com.civdevops.binancedemo.domain.testing

import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.profile.ProfileRepository
import com.civdevops.binancedemo.domain.session.SessionStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

class InMemoryProfileRepository : ProfileRepository {
    private val profiles = MutableStateFlow<Map<String, Profile>>(emptyMap())

    /** Called with each newly created profile, e.g. to seed its wallet in a fake store. */
    var onCreate: (Profile) -> Unit = {}

    val all: Map<String, Profile> get() = profiles.value

    override fun observeProfile(profileId: String): Flow<Profile?> = profiles.map { it[profileId] }

    override suspend fun createIfAbsent(profile: Profile): Boolean {
        if (profile.id in profiles.value) return false
        profiles.value = profiles.value + (profile.id to profile)
        onCreate(profile)
        return true
    }
}

class InMemorySessionStore : SessionStore {
    private val active = MutableStateFlow<String?>(null)
    private var demo: String? = null

    override val activeProfileId: Flow<String?> = active

    val activeNow: String? get() = active.value

    override suspend fun setActiveProfileId(profileId: String?) {
        active.value = profileId
    }

    override suspend fun demoProfileId(): String? = demo

    override suspend fun setDemoProfileId(profileId: String) {
        demo = profileId
    }
}
