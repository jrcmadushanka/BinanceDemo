package com.civdevops.binancedemo.domain.profile

import com.civdevops.binancedemo.domain.money.Usd
import kotlinx.coroutines.flow.Flow

enum class ProfileType { DEMO, EMAIL, GOOGLE }

/**
 * A signed-in identity with its own wallet and ledger (spec §8.2). [initialUsd] is the
 * `INITIAL_DEMO_CREDIT_USD` read once when the profile was created; it never changes afterwards
 * (spec §3 #11) and is what a reset re-seeds to.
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
     * Creates [profile] and its seed wallet `(initialUsd, 0 BTC)` in one transaction. If the profile
     * already exists nothing changes and this returns false: the seed never runs twice (spec §8.2).
     */
    suspend fun createIfAbsent(profile: Profile): Boolean
}
