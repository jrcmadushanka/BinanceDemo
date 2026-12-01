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

/** Which profile is signed in, and which local profile is the demo one (spec §6.2). Not secret. */
interface SessionStore {
    val activeProfileId: Flow<String?>

    suspend fun setActiveProfileId(profileId: String?)

    suspend fun demoProfileId(): String?

    suspend fun setDemoProfileId(profileId: String)
}

/**
 * Sign-in state (spec §6.2). The demo profile is one persistent local profile: it is created once,
 * funded with the configured credit at that moment, and reused on every later demo sign-in. An
 * account profile is keyed by the provider's uid (never the email) and funded the same way on its
 * first sign-in. Signing out never deletes data.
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
    /** The signed-in profile, or null when signed out (or its row is missing). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val activeProfile: Flow<Profile?> = store.activeProfileId.flatMapLatest { id ->
        if (id == null) flowOf(null) else profiles.observeProfile(id)
    }

    /**
     * The profile restored from the last session, or null (spec §6.1 step 3). An account profile is
     * restored only while the provider still has that account signed in; otherwise the session ends.
     */
    suspend fun restore(): Profile? {
        val profile = activeProfile.first()
        val stillSignedIn = profile?.type == ProfileType.DEMO || auth.currentUser()?.uid == profile?.id
        if (profile != null && !stillSignedIn) store.setActiveProfileId(null)
        return profile?.takeIf { stillSignedIn }
    }

    /** Opens [user]'s profile, creating and funding it on the first sign-in. */
    suspend fun startAccount(user: AuthUser): Profile {
        val created = Profile(
            id = user.uid,
            type = user.type,
            displayName = user.displayName?.takeIf { it.isNotBlank() } ?: user.email ?: ACCOUNT_NAME,
            initialUsd = config.config.value.initialDemoCredit,
            createdAt = wallClock.nowMillis(),
        )
        profiles.createIfAbsent(created)
        // A returning account keeps the profile (and credit) it was created with.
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

    /** Leaves the profile (its data stays) and, for an account, signs out of the provider too. */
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
