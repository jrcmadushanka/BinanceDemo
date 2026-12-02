package com.civdevops.binancedemo.domain.session

import com.civdevops.binancedemo.domain.auth.AuthRepository
import com.civdevops.binancedemo.domain.auth.AuthUser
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

/** Which profile is signed in and which local profile is the demo one. Nothing secret in here. */
interface SessionStore {
    val activeProfileId: Flow<String?>

    suspend fun setActiveProfileId(profileId: String?)

    suspend fun demoProfileId(): String?

    suspend fun setDemoProfileId(profileId: String)
}

/**
 * Handles who is signed in. The demo profile is a single local profile that gets created and funded
 * once and then reused every time someone picks demo. Account profiles use the provider uid (not
 * the email) and get funded the same way on first sign in. Signing out never deletes anything.
 */
@Suppress("LongParameterList")
class SessionManager(
    private val store: SessionStore,
    private val profiles: ProfileRepository,
    private val config: ConfigRepository,
    private val ids: IdGenerator,
    private val wallClock: WallClock,
    private val auth: AuthRepository,
) {
    /** Current profile, or null if signed out (or the row is missing). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val activeProfile: Flow<Profile?> = store.activeProfileId.flatMapLatest { id ->
        if (id == null) flowOf(null) else profiles.observeProfile(id)
    }

    /**
     * Profile from the last session, or null. An account profile only comes back if the provider
     * still has that account signed in, otherwise we end the session.
     */
    suspend fun restore(): Profile? {
        val profile = activeProfile.first()
        val stillSignedIn = profile?.type == ProfileType.DEMO || auth.currentUser()?.uid == profile?.id
        if (profile != null && !stillSignedIn) store.setActiveProfileId(null)
        return profile?.takeIf { stillSignedIn }
    }

    /** Opens the profile for [user], creating and funding it the first time. */
    suspend fun startAccount(user: AuthUser): Profile {
        val created = Profile(
            id = user.uid,
            type = user.type,
            displayName = user.displayName?.takeIf { it.isNotBlank() } ?: user.email ?: ACCOUNT_NAME,
            initialUsd = config.config.value.initialDemoCredit,
            createdAt = wallClock.nowMillis(),
        )
        profiles.createIfAbsent(created)
        // Returning users keep their profile and original credit.
        val profile = profiles.observeProfile(user.uid).first() ?: created
        store.setActiveProfileId(profile.id)
        return profile
    }

    suspend fun startDemo(): Profile {
        val existing = store.demoProfileId()?.let { profiles.observeProfile(it).first() }
        val profile = existing ?: createDemoProfile()
        store.setActiveProfileId(profile.id)
        return profile
    }

    /** Leaves the profile (data is kept). For accounts we also sign out of the provider. */
    suspend fun signOut() {
        val profile = activeProfile.first()
        store.setActiveProfileId(null)
        if (profile != null && profile.type != ProfileType.DEMO) auth.signOut()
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
        const val ACCOUNT_NAME = "Account"
    }
}
