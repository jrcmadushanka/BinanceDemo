package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.data.binance.transport.HttpResponse
import com.civdevops.binancedemo.data.binance.transport.HttpTransport
import com.civdevops.binancedemo.data.binance.transport.TransportFailure
import com.civdevops.binancedemo.domain.market.BINANCE_DEFAULT_WEIGHT_LIMIT_PER_MINUTE
import com.civdevops.binancedemo.domain.market.BINANCE_MAX_CONCURRENT_REST_REQUESTS
import com.civdevops.binancedemo.domain.market.BINANCE_MAX_TRANSIENT_RETRIES
import com.civdevops.binancedemo.domain.market.SuspendReason
import com.civdevops.binancedemo.domain.market.ratelimit.CooldownStore
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitPersistence
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitPolicy
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitPolicy.Admission
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.market.ratelimit.RequestKind
import com.civdevops.binancedemo.domain.market.stream.AttemptBudget
import com.civdevops.binancedemo.domain.network.ConnectivityMonitor
import com.civdevops.binancedemo.domain.time.BootCounter
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.WallClock
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** Why a Binance call failed. */
sealed interface BinanceError {
    /** Cooling down after a 429. [untilWall] is null while we wait for the probe. */
    data class RateLimited(val untilWall: Long?) : BinanceError

    /** Banned after a 418. [untilWall] is null while we wait for the probe. */
    data class Banned(val untilWall: Long?) : BinanceError

    /**
     * 403 (maybe a WAF block) or 451 (region blocked). We don't retry for the rest of the session
     * and don't switch hosts.
     */
    data class Restricted(val status: Int) : BinanceError

    /** Got a 2xx but the body doesn't parse, e.g. a captive portal HTML page. */
    data object InvalidResponse : BinanceError

    /** 400, 404 or some other 4xx. That's a bug on our side so we never retry. */
    data class ClientError(val status: Int) : BinanceError

    /** 5xx or a timeout after the retries ran out. [status] is null if there was no response at all. */
    data class ServerError(val status: Int?) : BinanceError

    /** No network, so wait for [ConnectivityMonitor] instead of retrying. */
    data object Offline : BinanceError

    /** Network looks fine but every host failed to connect. */
    data object Unreachable : BinanceError

    /** TLS failed. We never retry this on another path. */
    data object SecurityError : BinanceError
}

sealed interface BinanceResult<out T> {
    data class Success<T>(val value: T) : BinanceResult<T>

    data class Failure(val error: BinanceError) : BinanceResult<Nothing>
}

/** A 2xx body plus the monotonic times around the request (needed for the clock sync). */
data class Received(val body: String, val sentElapsed: Long, val receivedElapsed: Long)

/** A block that lasts for the whole session, no automatic retries. */
enum class Restriction(val reason: SuspendReason) {
    FORBIDDEN(SuspendReason.RESTRICTED),
    REGIONAL(SuspendReason.RESTRICTED),
    SECURITY(SuspendReason.SECURITY),
}

/** Answer to "can I open a new WebSocket right now?". */
sealed interface WsAdmission {
    data class Allowed(val host: BinanceHost, val url: String) : WsAdmission

    data class RateLimited(val reason: SuspendReason) : WsAdmission

    /** Too many attempts recently, wait until [retryAtElapsed]. */
    data class BudgetExhausted(val retryAtElapsed: Long) : WsAdmission

    data class Blocked(val restriction: Restriction) : WsAdmission
}

/**
 * Everything that talks to Binance goes through here, every REST call and every new WebSocket. It
 * keeps the global rate limit state ([RateLimitPolicy]) and saves it, sends the single probe after a
 * cooldown, limits how many requests run at once, shares identical requests that are already in
 * flight, delays non essential calls when the weight is high, retries temporary failures, and only
 * switches hosts when a connection fails.
 *
 * [scope] runs the shared requests and the probe, so it has to outlive the callers (app scope).
 */
// Kept as one class on purpose, splitting up the steps of a request would make the rules hard to follow.
@Suppress("LongParameterList", "TooManyFunctions")
class BinanceGateway(
    private val scope: CoroutineScope,
    private val http: HttpTransport,
    private val hosts: BinanceHosts,
    private val connectivity: ConnectivityMonitor,
    private val cooldownStore: CooldownStore,
    private val bootCounter: BootCounter,
    private val elapsed: ElapsedClock,
    private val wall: WallClock,
    private val serverClock: WallClock,
    private val random: Random = Random.Default,
    private val budget: AttemptBudget = AttemptBudget(),
) {
    private val lock = Mutex()
    private val state = MutableStateFlow<RateLimitState>(RateLimitState.Open)
    private val restrictionState = MutableStateFlow<Restriction?>(null)
    private val permits = Semaphore(BINANCE_MAX_CONCURRENT_REST_REQUESTS)
    private val inFlight = mutableMapOf<BinanceRequest, Deferred<BinanceResult<Received>>>()
    private val weight = WeightTracker()
    private var probeJob: Job? = null

    val rateLimit: StateFlow<RateLimitState> = state.asStateFlow()

    val restriction: StateFlow<Restriction?> = restrictionState.asStateFlow()

    val host: StateFlow<BinanceHost> get() = hosts.current

    /** Restores a saved cooldown at startup and schedules the probe if one is pending. */
    suspend fun restore() {
        val persisted = cooldownStore.load()
        lock.withLock {
            state.value = RateLimitPersistence.restore(
                persisted,
                elapsed.elapsedMillis(),
                wall.nowMillis(),
                bootCounter.bootCount(),
            )
            scheduleProbeLocked()
        }
    }

    /** REQUEST_WEIGHT limit from `exchangeInfo.rateLimits`. */
    suspend fun setWeightLimit(limit: Int) = lock.withLock { weight.limit = limit }

    /** Sends [request], or joins an identical request that's already running. */
    suspend fun execute(request: BinanceRequest): BinanceResult<Received> {
        val shared = lock.withLock {
            inFlight.getOrPut(request) {
                scope.async {
                    try {
                        run(request)
                    } finally {
                        lock.withLock { inFlight.remove(request) }
                    }
                }
            }
        }
        return shared.await()
    }

    /** Can we open a new WebSocket? Checks restrictions, then the rate limit, then the attempt budget. */
    suspend fun admitWebSocket(): WsAdmission {
        val (admission, changed) = lock.withLock {
            val restriction = restrictionState.value
            if (restriction != null) return WsAdmission.Blocked(restriction)
            val now = elapsed.elapsedMillis()
            val admitted = admitLocked(RequestKind.WS_CONNECT, now)
            val admission = when {
                admitted.admission is Admission.Rejected -> WsAdmission.RateLimited(rateLimitReason())
                !budget.tryAcquire(now) -> WsAdmission.BudgetExhausted(budget.nextAllowedAt(now) ?: now)
                else -> hosts.current.value.let { WsAdmission.Allowed(it, it.ws + BINANCE_STREAM_PATH) }
            }
            admission to admitted.changed
        }
        if (changed) persist()
        return admission
    }

    /**
     * Tells the gateway how a socket on [host] ended. A handshake refused with 429/418 starts the
     * global cooldown, and 403/451 or TLS errors block for the session. Returns why the stream has
     * to stay stopped, or null if it can reconnect.
     */
    suspend fun onWebSocketFailure(
        host: BinanceHost,
        failure: TransportFailure?,
        httpStatus: Int?,
        retryAfter: String?,
    ): SuspendReason? = when {
        httpStatus == HTTP_TOO_MANY_REQUESTS || httpStatus == HTTP_BANNED -> {
            onRateLimited(httpStatus, retryAfter)
            rateLimitReason()
        }

        httpStatus == HTTP_FORBIDDEN -> restrict(Restriction.FORBIDDEN).reason

        httpStatus == HTTP_UNAVAILABLE_FOR_LEGAL_REASONS -> restrict(Restriction.REGIONAL).reason

        failure is TransportFailure.Tls -> restrict(Restriction.SECURITY).reason

        else -> {
            if (failure is TransportFailure.Unreachable && connectivity.status.value.validated) hosts.failover(host)
            null
        }
    }

    private sealed interface Step {
        data class Done(val result: BinanceResult<Received>) : Step

        /** Try again right away (on another host). */
        data object Again : Step

        /** Temporary failure, uses up one retry. */
        data class Transient(val status: Int?) : Step
    }

    private suspend fun run(request: BinanceRequest): BinanceResult<Received> {
        var retries = 0
        while (true) {
            when (val step = attemptOnce(request)) {
                is Step.Done -> return step.result

                Step.Again -> Unit

                is Step.Transient -> {
                    if (retries >= BINANCE_MAX_TRANSIENT_RETRIES) return failure(BinanceError.ServerError(step.status))
                    delay(retryDelayMs(retries))
                    retries++
                }
            }
        }
    }

    private suspend fun attemptOnce(request: BinanceRequest): Step = when (val admission = admit(request.kind)) {
        null -> Step.Done(failure(BinanceError.Offline))
        is Admission.Rejected -> Step.Done(failure(rateLimitError(admission.untilWall)))
        else -> send(request, isProbe = admission == Admission.AllowedAsProbe)
    }

    /** Admission for one attempt, or null if there's no network. */
    private suspend fun admit(kind: RequestKind): Admission? {
        // Check offline first so waiting for the network doesn't use up a probe.
        if (!connectivity.status.value.validated) return null
        deferForWeight(kind)
        val (admission, changed) = lock.withLock { admitLocked(kind, elapsed.elapsedMillis()) }
        if (changed) persist()
        return admission
    }

    private suspend fun send(request: BinanceRequest, isProbe: Boolean): Step {
        val host = hosts.current.value
        val sent = elapsed.elapsedMillis()
        val response = try {
            permits.withPermit { http.execute(host.rest, request) }
        } catch (e: TransportFailure) {
            return onTransportFailure(e, host, isProbe)
        }
        val received = elapsed.elapsedMillis()
        lock.withLock { weight.record(response, serverClock.nowMillis()) }
        return onResponse(response, isProbe, Received(response.body, sent, received))
    }

    private suspend fun onResponse(response: HttpResponse, isProbe: Boolean, received: Received): Step {
        val code = response.code
        val step = when {
            response.isSuccessful -> Step.Done(BinanceResult.Success(received))

            code == HTTP_TOO_MANY_REQUESTS || code == HTTP_BANNED -> {
                onRateLimited(code, response.header(HEADER_RETRY_AFTER))
                Step.Done(failure(rateLimitError(currentUntilWall())))
            }

            code == HTTP_FORBIDDEN -> restricted(Restriction.FORBIDDEN, code)

            code == HTTP_UNAVAILABLE_FOR_LEGAL_REASONS -> restricted(Restriction.REGIONAL, code)

            code >= HTTP_SERVER_ERROR -> Step.Transient(code)

            else -> Step.Done(failure(BinanceError.ClientError(code)))
        }
        if (isProbe) {
            // After a 429/418 we're already in a new cooldown, so this does nothing in that case.
            onProbeResult(step is Step.Done && step.result is BinanceResult.Success && isServerTime(received.body))
        }
        // The probe is only one request, so a temporary failure is final for it.
        return if (isProbe && step is Step.Transient) Step.Done(failure(BinanceError.ServerError(code))) else step
    }

    private suspend fun onTransportFailure(failure: TransportFailure, host: BinanceHost, isProbe: Boolean): Step {
        val step = when (failure) {
            is TransportFailure.Tls -> {
                restrict(Restriction.SECURITY)
                Step.Done(failure(BinanceError.SecurityError))
            }

            is TransportFailure.Unreachable -> when {
                !connectivity.status.value.validated -> Step.Done(failure(BinanceError.Offline))
                hosts.failover(host) -> Step.Again
                else -> Step.Done(failure(BinanceError.Unreachable))
            }

            is TransportFailure.Timeout, is TransportFailure.Io -> Step.Transient(null)
        }
        // The probe never gets retried, any failure doubles the cooldown.
        if (!isProbe) return step
        onProbeResult(false)
        return if (step is Step.Done) step else Step.Done(failure(BinanceError.ServerError(null)))
    }

    private suspend fun restricted(restriction: Restriction, status: Int): Step {
        restrict(restriction)
        return Step.Done(failure(BinanceError.Restricted(status)))
    }

    private fun restrict(restriction: Restriction): Restriction {
        restrictionState.compareAndSet(null, restriction)
        return restriction
    }

    private suspend fun onRateLimited(status: Int, retryAfter: String?) {
        lock.withLock {
            state.value = RateLimitPolicy.onRateLimited(
                state.value,
                status,
                retryAfter,
                elapsed.elapsedMillis(),
                wall.nowMillis(),
            )
            scheduleProbeLocked()
        }
        persist()
    }

    private suspend fun onProbeResult(success: Boolean) {
        lock.withLock {
            state.value = RateLimitPolicy.onProbeResult(state.value, success, elapsed.elapsedMillis(), wall.nowMillis())
        }
        persist()
    }

    private data class Admitted(val admission: Admission, val changed: Boolean)

    private fun admitLocked(kind: RequestKind, now: Long): Admitted {
        val decision = RateLimitPolicy.admit(state.value, kind, now)
        val changed = decision.state != state.value
        state.value = decision.state
        return Admitted(decision.admission, changed)
    }

    /** Waits for the cooldown to end in one coroutine, then sends the `/time` probe. */
    private fun scheduleProbeLocked() {
        if (state.value == RateLimitState.Open || probeJob?.isActive == true) return
        probeJob = scope.launch { probeLoop() }
    }

    private suspend fun probeLoop() {
        while (true) {
            val waitMs = when (val current = state.value) {
                RateLimitState.Open -> return
                is RateLimitState.CoolingDown -> current.untilElapsed - elapsed.elapsedMillis()
                is RateLimitState.Banned -> current.untilElapsed - elapsed.elapsedMillis()
                is RateLimitState.ProbeRequired -> if (current.probeInFlight) return else 0L
            }
            if (waitMs > 0) {
                delay(waitMs)
            } else {
                connectivity.status.first { it.validated }
                run(BinanceRequest.time(RequestKind.PROBE))
            }
        }
    }

    private suspend fun persist() {
        cooldownStore.save(RateLimitPersistence.toPersisted(state.value, bootCounter.bootCount()))
    }

    private suspend fun deferForWeight(kind: RequestKind) {
        val waitMs = lock.withLock { weight.deferMs(kind, serverClock.nowMillis()) }
        if (waitMs > 0) delay(waitMs)
    }

    private fun currentUntilWall(): Long? = when (val current = state.value) {
        is RateLimitState.CoolingDown -> current.untilWall
        is RateLimitState.Banned -> current.untilWall
        else -> null
    }

    private fun isBanned(): Boolean = when (val current = state.value) {
        is RateLimitState.Banned -> true
        is RateLimitState.ProbeRequired -> current.banned
        else -> false
    }

    private fun rateLimitReason(): SuspendReason = if (isBanned()) SuspendReason.BANNED else SuspendReason.RATE_LIMITED

    private fun rateLimitError(untilWall: Long?): BinanceError =
        if (isBanned()) BinanceError.Banned(untilWall) else BinanceError.RateLimited(untilWall)

    /** 1 s then 2 s, each times a random factor between 0.5 and 1. */
    private fun retryDelayMs(retry: Int): Long =
        ((RETRY_BASE_DELAY_MS shl retry) * random.nextDouble(JITTER_MIN, JITTER_MAX)).toLong()

    private fun isServerTime(body: String): Boolean = runCatching { BinanceParsers.parseServerTime(body) }.isSuccess

    private fun failure(error: BinanceError) = BinanceResult.Failure(error)

    private companion object {
        const val HTTP_FORBIDDEN = 403
        const val HTTP_BANNED = 418
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val HTTP_UNAVAILABLE_FOR_LEGAL_REASONS = 451
        const val HTTP_SERVER_ERROR = 500
        const val HEADER_RETRY_AFTER = "Retry-After"
        const val RETRY_BASE_DELAY_MS = 1_000L
        const val JITTER_MIN = 0.5
        const val JITTER_MAX = 1.0
    }
}

/** Tracks `X-MBX-USED-WEIGHT-1M`. Not thread safe, the gateway holds its lock while using it. */
internal class WeightTracker {
    var limit: Int = BINANCE_DEFAULT_WEIGHT_LIMIT_PER_MINUTE
    private var used = 0
    private var usedMinute = -1L

    fun record(response: HttpResponse, nowServerMillis: Long) {
        val header = response.header(HEADER_USED_WEIGHT)?.trim()?.toIntOrNull() ?: return
        used = header
        usedMinute = nowServerMillis / MILLIS_PER_MINUTE
    }

    /** How long a [kind] request has to wait, 0 means send now. The count resets every minute. */
    fun deferMs(kind: RequestKind, nowServerMillis: Long): Long {
        val usedNow = if (usedMinute == nowServerMillis / MILLIS_PER_MINUTE) used else 0
        val until = RateLimitPolicy.deferUntil(kind, usedNow, limit, nowServerMillis) ?: return 0
        return until - nowServerMillis
    }

    private companion object {
        const val HEADER_USED_WEIGHT = "X-MBX-USED-WEIGHT-1M"
        const val MILLIS_PER_MINUTE = 60_000L
    }
}
