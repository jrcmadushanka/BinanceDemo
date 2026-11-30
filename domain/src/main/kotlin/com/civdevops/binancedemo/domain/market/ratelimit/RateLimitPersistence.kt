package com.civdevops.binancedemo.domain.market.ratelimit

/**
 * What survives a restart (DataStore). Spec §7.4 lists `{reason, untilWallMillis, setAtElapsed,
 * bootCount}`; this stores the elapsed deadline directly instead of `setAtElapsed`, plus the duration
 * needed to double it after a failed probe.
 */
data class PersistedCooldown(
    val banned: Boolean,
    val untilElapsed: Long,
    val untilWall: Long,
    val durationMs: Long,
    val probeRequired: Boolean,
    val bootCount: Int,
)

/** Saves and restores the rate-limit state so logout, restart or reboot never clears it (spec §7.4). */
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
     * Same boot: the later of the elapsed and wall deadlines. After a reboot (elapsed time restarted):
     * the wall deadline. An expired cooldown still needs its probe.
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
