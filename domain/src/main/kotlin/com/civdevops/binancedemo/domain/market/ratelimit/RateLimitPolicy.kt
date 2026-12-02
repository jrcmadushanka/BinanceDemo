package com.civdevops.binancedemo.domain.market.ratelimit

import com.civdevops.binancedemo.domain.market.BINANCE_418_FALLBACK_COOLDOWN_SECONDS
import com.civdevops.binancedemo.domain.market.BINANCE_429_FALLBACK_COOLDOWN_SECONDS
import com.civdevops.binancedemo.domain.market.BINANCE_MAX_COOLDOWN_MS
import com.civdevops.binancedemo.domain.market.BINANCE_RATE_LIMIT_SAFETY_PERCENT

/**
 * Binance rate limit rules written as pure state changes. `BinanceGateway` holds the state, saves
 * it with [RateLimitPersistence] and calls [admit] before every REST call and every new WebSocket.
 *
 * How it works:
 * - 429 means cool down for `Retry-After` seconds (60 s if missing). 418 means banned (3 h if
 *   missing).
 * - A cooldown never gets shorter. A 418 during a 429 cooldown turns it into a ban.
 * - When the deadline passes we let exactly one probe through. If it works we're open again, if not
 *   the cooldown doubles (up to [BINANCE_MAX_COOLDOWN_MS]).
 * - None of this can be changed at runtime.
 */
object RateLimitPolicy {
    sealed interface Admission {
        data object Allowed : Admission

        data object AllowedAsProbe : Admission

        /** [untilWall] is when the cooldown ends, or null while we wait for the probe. */
        data class Rejected(val untilWall: Long?) : Admission
    }

    data class Decision(val admission: Admission, val state: RateLimitState)

    /** `Retry-After` in whole seconds, or null if it's missing or not a positive number. */
    fun parseRetryAfterSeconds(header: String?): Long? {
        val trimmed = header?.trim().orEmpty()
        if (trimmed.isEmpty() || !trimmed.all { it in '0'..'9' }) return null
        return trimmed.toLongOrNull()?.takeIf { it > 0 }
    }

    fun onRateLimited(
        current: RateLimitState,
        status: Int,
        retryAfterHeader: String?,
        nowElapsed: Long,
        nowWall: Long,
    ): RateLimitState {
        require(status == HTTP_TOO_MANY_REQUESTS || status == HTTP_BANNED) { "not a rate-limit status: $status" }
        val isBan = status == HTTP_BANNED
        val fallbackSeconds =
            if (isBan) BINANCE_418_FALLBACK_COOLDOWN_SECONDS else BINANCE_429_FALLBACK_COOLDOWN_SECONDS
        val requestedMs = (parseRetryAfterSeconds(retryAfterHeader) ?: fallbackSeconds) * MILLIS_PER_SECOND
        val now = Now(nowElapsed, nowWall)
        return when (current) {
            RateLimitState.Open -> cooldown(isBan, requestedMs, now)

            is RateLimitState.ProbeRequired ->
                cooldown(isBan || current.banned, maxOf(requestedMs, doubled(current.durationMs)), now)

            is RateLimitState.CoolingDown -> extend(Deadline.of(current), isBan, requestedMs, now)

            is RateLimitState.Banned -> extend(Deadline.of(current), true, requestedMs, now)
        }
    }

    fun admit(current: RateLimitState, kind: RequestKind, nowElapsed: Long): Decision = when (current) {
        RateLimitState.Open -> Decision(Admission.Allowed, current)
        is RateLimitState.CoolingDown -> admitCooling(current, Deadline.of(current), kind, nowElapsed)
        is RateLimitState.Banned -> admitCooling(current, Deadline.of(current), kind, nowElapsed)
        is RateLimitState.ProbeRequired -> admitProbe(current, kind)
    }

    fun onProbeResult(current: RateLimitState, success: Boolean, nowElapsed: Long, nowWall: Long): RateLimitState =
        when {
            current !is RateLimitState.ProbeRequired || !current.probeInFlight -> current
            success -> RateLimitState.Open
            else -> cooldown(current.banned, doubled(current.durationMs), Now(nowElapsed, nowWall))
        }

    /**
     * Once `X-MBX-USED-WEIGHT-1M` gets close to the limit, non essential calls wait for the next
     * minute. Returns that time (server clock) or null if the call can go now.
     */
    fun deferUntil(kind: RequestKind, usedWeight: Int, weightLimit: Int, nowServerMillis: Long): Long? {
        if (kind != RequestKind.NON_ESSENTIAL) return null
        val atThreshold = usedWeight.toLong() * PERCENT >= weightLimit.toLong() * BINANCE_RATE_LIMIT_SAFETY_PERCENT
        return if (atThreshold) (nowServerMillis / MILLIS_PER_MINUTE + 1) * MILLIS_PER_MINUTE else null
    }

    private data class Now(val elapsed: Long, val wall: Long)

    private fun admitCooling(state: RateLimitState, deadline: Deadline, kind: RequestKind, nowElapsed: Long) =
        if (nowElapsed < deadline.untilElapsed) {
            Decision(Admission.Rejected(deadline.untilWall), state)
        } else {
            admitProbe(RateLimitState.ProbeRequired(deadline.durationMs, deadline.banned, probeInFlight = false), kind)
        }

    private fun admitProbe(state: RateLimitState.ProbeRequired, kind: RequestKind): Decision =
        if (kind == RequestKind.PROBE && !state.probeInFlight) {
            Decision(Admission.AllowedAsProbe, state.copy(probeInFlight = true))
        } else {
            Decision(Admission.Rejected(null), state)
        }

    /** Keeps the later deadline and turns it into a ban if either side is a ban. */
    private fun extend(current: Deadline, banned: Boolean, requestedMs: Long, now: Now): RateLimitState =
        if (current.untilElapsed >= now.elapsed + requestedMs) {
            current.copy(banned = banned).toState()
        } else {
            cooldown(banned, requestedMs, now)
        }

    private fun cooldown(banned: Boolean, durationMs: Long, now: Now): RateLimitState =
        Deadline(banned, now.elapsed + durationMs, now.wall + durationMs, durationMs).toState()

    private fun doubled(durationMs: Long): Long = minOf(BINANCE_MAX_COOLDOWN_MS, durationMs * 2)

    private const val HTTP_TOO_MANY_REQUESTS = 429
    private const val HTTP_BANNED = 418
    private const val MILLIS_PER_SECOND = 1_000L
    private const val MILLIS_PER_MINUTE = 60_000L
    private const val PERCENT = 100L
}
