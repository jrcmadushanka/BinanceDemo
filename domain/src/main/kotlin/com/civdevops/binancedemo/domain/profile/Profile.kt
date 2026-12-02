package com.civdevops.binancedemo.domain.profile

import com.civdevops.binancedemo.domain.money.Usd
import kotlinx.coroutines.flow.Flow

enum class ProfileType { DEMO, EMAIL, GOOGLE }

/**
 * A signed in user with their own wallet and ledger. [initialUsd] is the starting credit read from
 * config when the profile was created. It never changes after that and a reset goes back to it.
 */
data class Profile(
    val id: String,
    val type: ProfileType,
    val displayName: String,
    val initialUsd: Usd,
    val createdAt: Long,
)

interface ProfileRepository {
    fun observeProfile(profileId: String): Flow<Profile?>

    /**
     * Creates [profile] and its starting wallet `(initialUsd, 0 BTC)` in one transaction. If the
     * profile already exists nothing happens and it returns false, so a profile is never funded
     * twice.
     */
    suspend fun createIfAbsent(profile: Profile): Boolean
}
