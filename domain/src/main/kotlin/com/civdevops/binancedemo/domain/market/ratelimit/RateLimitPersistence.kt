package com.civdevops.binancedemo.domain.market.ratelimit

/**
 * The part of the rate limit state we save to DataStore. We keep the elapsed deadline itself (not
 * the time it was set) and the duration, so we can double it if the probe fails.
 */
data class PersistedCooldown(
    val banned: Boolean,
    val untilElapsed: Long,
    val untilWall: Long,
    val durationMs: Long,
    val probeRequired: Boolean,
    val bootCount: Int,
)

/** Saves and restores the rate limit state so logout, restart or reboot can't clear it. */
object RateLimitPersistence {

    fun toPersisted(state: RateLimitState, bootCount: Int): PersistedCooldown? = when (state) {
        RateLimitState.Open -> null

        is RateLimitState.CoolingDown -> Deadline.of(state).persisted(bootCount)

        is RateLimitState.Banned -> Deadline.of(state).persisted(bootCount)

        is RateLimitState.ProbeRequired -> PersistedCooldown(
            banned = state.banned,
            untilElapsed = 0L,
            untilWall = 0L,
            durationMs = state.durationMs,
            probeRequired = true,
            bootCount = bootCount,
        )
    }

    /**
     * Same boot: use whichever of the elapsed and wall deadlines is later. After a reboot the
     * elapsed clock restarted so only the wall deadline is usable. Even an expired cooldown still
     * needs its probe.
     */
    fun restore(persisted: PersistedCooldown?, nowElapsed: Long, nowWall: Long, bootCount: Int): RateLimitState {
        if (persisted == null) return RateLimitState.Open
        val remaining = if (persisted.probeRequired) 0L else remainingMs(persisted, nowElapsed, nowWall, bootCount)
        return if (remaining <= 0) {
            RateLimitState.ProbeRequired(persisted.durationMs, persisted.banned, probeInFlight = false)
        } else {
            Deadline(persisted.banned, nowElapsed + remaining, nowWall + remaining, persisted.durationMs).toState()
        }
    }

    private fun remainingMs(persisted: PersistedCooldown, nowElapsed: Long, nowWall: Long, bootCount: Int): Long {
        val wallRemaining = persisted.untilWall - nowWall
        val sameBoot = persisted.bootCount == bootCount
        return if (sameBoot) maxOf(wallRemaining, persisted.untilElapsed - nowElapsed) else wallRemaining
    }

    private fun Deadline.persisted(bootCount: Int) =
        PersistedCooldown(banned, untilElapsed, untilWall, durationMs, probeRequired = false, bootCount = bootCount)
}
