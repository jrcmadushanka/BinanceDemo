package com.civdevops.binancedemo.domain.market.ratelimit

/** What a Binance call is for. Decides how the rate-limit policy treats it (spec §7.4). */
enum class RequestKind {
    /** `/api/v3/time` sent to test whether a cooldown can end. */
    PROBE,

    /** Needed for correctness, e.g. the klines backfill. Never deferred for weight. */
    ESSENTIAL,

    /** Nice to have, e.g. ticker or exchangeInfo. Deferred when the weight is high. */
    NON_ESSENTIAL,

    /** A new WebSocket connection attempt. */
    WS_CONNECT,
}

sealed interface RateLimitState {
    data object Open : RateLimitState

    data class CoolingDown(val untilElapsed: Long, val untilWall: Long, val durationMs: Long) : RateLimitState

    data class Banned(val untilElapsed: Long, val untilWall: Long, val durationMs: Long) : RateLimitState

    /** The deadline has passed; one probe must succeed before anything else is sent. */
    data class ProbeRequired(val durationMs: Long, val banned: Boolean, val probeInFlight: Boolean) :
        RateLimitState
}

/** The common shape of [RateLimitState.CoolingDown] and [RateLimitState.Banned]. */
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
