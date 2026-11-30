package com.civdevops.binancedemo.domain.market.ratelimit

/**
 * Persists the rate-limit cooldown (spec §7.4) so a restart, logout or profile switch never clears
 * it. Saving null clears it (the gateway is Open).
 */
interface CooldownStore {
    suspend fun load(): PersistedCooldown?

    suspend fun save(cooldown: PersistedCooldown?)
}
