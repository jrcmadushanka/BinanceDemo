package com.civdevops.binancedemo.domain.market.ratelimit

/** What a Binance call is for. The rate limit policy treats each kind differently. */
enum class RequestKind {
    /** `/api/v3/time` call to check if the cooldown can end. */
    PROBE,

    /** Needed for correct data, like the klines backfill. Never delayed because of weight. */
    ESSENTIAL,

    /** Nice to have, like the ticker or exchangeInfo. Delayed when weight is high. */
    NON_ESSENTIAL,

    WS_CONNECT,
}

sealed interface RateLimitState {
    data object Open : RateLimitState

    data class CoolingDown(val untilElapsed: Long, val untilWall: Long, val durationMs: Long) : RateLimitState

    data class Banned(val untilElapsed: Long, val untilWall: Long, val durationMs: Long) : RateLimitState

    /** Deadline passed, one probe has to succeed before anything else goes out. */
    data class ProbeRequired(val durationMs: Long, val banned: Boolean, val probeInFlight: Boolean) :
        RateLimitState
}

/** Shared fields of [RateLimitState.CoolingDown] and [RateLimitState.Banned]. */
internal data class Deadline(val banned: Boolean, val untilElapsed: Long, val untilWall: Long, val durationMs: Long) {
    fun toState(): RateLimitState = if (banned) {
        RateLimitState.Banned(untilElapsed, untilWall, durationMs)
    } else {
        RateLimitState.CoolingDown(untilElapsed, untilWall, durationMs)
    }

    companion object {
        fun of(state: RateLimitState.CoolingDown) =
            Deadline(false, state.untilElapsed, state.untilWall, state.durationMs)

        fun of(state: RateLimitState.Banned) = Deadline(true, state.untilElapsed, state.untilWall, state.durationMs)
    }
}
