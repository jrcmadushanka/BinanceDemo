package com.civdevops.binancedemo.domain.session

import com.civdevops.binancedemo.domain.config.ConfigRepository
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.profile.ProfileRepository
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.time.IdGenerator
import com.civdevops.binancedemo.domain.time.WallClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/** Which profile is signed in, and which local profile is the demo one (spec §6.2). Not secret. */
interface SessionStore {
    val activeProfileId: Flow<String?>

    suspend fun setActiveProfileId(profileId: String?)

    suspend fun demoProfileId(): String?

    suspend fun setDemoProfileId(profileId: String)
}

/**
 * Sign-in state (spec §6.2). The demo profile is one persistent local profile: it is created once,
 * funded with the configured credit at that moment, and reused on every later demo sign-in. Signing
 * out never deletes data.
 */
class SessionManager(
    private val store: SessionStore,
    private val profiles: ProfileRepository,
    private val config: ConfigRepository,
    private val ids: IdGenerator,
    private val wallClock: WallClock,
) {
    /** The signed-in profile, or null when signed out (or its row is missing). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val activeProfile: Flow<Profile?> = store.activeProfileId.flatMapLatest { id ->
        if (id == null) flowOf(null) else profiles.observeProfile(id)
    }

    /** The profile restored from the last session, or null (spec §6.1 step 3). */
    suspend fun restore(): Profile? = activeProfile.first()

    suspend fun startDemo(): Profile {
        val existing = store.demoProfileId()?.let { profiles.observeProfile(it).first() }
        val profile = existing ?: createDemoProfile()
        store.setActiveProfileId(profile.id)
        return profile
    }

    suspend fun signOut() {
        store.setActiveProfileId(null)
    }

    private suspend fun createDemoProfile(): Profile {
        val profile = Profile(
            id = DEMO_PREFIX + ids.newId(),
            type = ProfileType.DEMO,
            displayName = DEMO_NAME,
            initialUsd = config.config.value.initialDemoCredit,
            createdAt = wallClock.nowMillis(),
        )
        profiles.createIfAbsent(profile)
        store.setDemoProfileId(profile.id)
        return profile
    }

    companion object {
        const val DEMO_PREFIX = "demo-"
        const val DEMO_NAME = "Demo"
    }
}
