package com.civdevops.binancedemo.domain.market.ratelimit

/**
 * Saves the rate limit cooldown so restarting, logging out or switching profile doesn't reset it.
 * Saving null clears it.
 */
interface CooldownStore {
    suspend fun load(): PersistedCooldown?

    suspend fun save(cooldown: PersistedCooldown?)
}
