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

/** Why a Binance call produced no result (spec §7.4 error table). */
sealed interface BinanceError {
    /** Cooling down after a 429. [untilWall] is null while waiting for the probe. */
    data class RateLimited(val untilWall: Long?) : BinanceError

    /** Banned after a 418. [untilWall] is null while waiting for the probe. */
    data class Banned(val untilWall: Long?) : BinanceError

    /** 403 (possible WAF block) or 451 (region). Not retried this session, no host switch. */
    data class Restricted(val status: Int) : BinanceError

    /** A 2xx body that does not parse, e.g. captive-portal HTML. */
    data object InvalidResponse : BinanceError

    /** 400, 404 or another 4xx: a configuration error. Never retried. */
    data class ClientError(val status: Int) : BinanceError

    /** 5xx or a timeout after the transient retries. [status] is null when there was no response. */
    data class ServerError(val status: Int?) : BinanceError

    /** No validated network: wait for [ConnectivityMonitor] instead of retrying. */
    data object Offline : BinanceError

    /** Every host failed at connection level although the network is validated. */
    data object Unreachable : BinanceError

    /** TLS failure. Never retried over any other path. */
    data object SecurityError : BinanceError
}

sealed interface BinanceResult<out T> {
    data class Success<T>(val value: T) : BinanceResult<T>

    data class Failure(val error: BinanceError) : BinanceResult<Nothing>
}

/** A 2xx body with the monotonic times around the attempt that produced it (for clock sync). */
data class Received(val body: String, val sentElapsed: Long, val receivedElapsed: Long)

/** A block that lasts for the session: no automatic retries (spec §7.4, §7.5). */
enum class Restriction(val reason: SuspendReason) {
    FORBIDDEN(SuspendReason.RESTRICTED),
    REGIONAL(SuspendReason.RESTRICTED),
    SECURITY(SuspendReason.SECURITY),
}

/** The answer to "may I open a new WebSocket now?". */
sealed interface WsAdmission {
    data class Allowed(val host: BinanceHost, val url: String) : WsAdmission

    data class RateLimited(val reason: SuspendReason) : WsAdmission

    /** The attempt budget is full until [retryAtElapsed]. */
    data class BudgetExhausted(val retryAtElapsed: Long) : WsAdmission

    data class Blocked(val restriction: Restriction) : WsAdmission
}

/**
 * The single door to Binance (spec §3 #9, §7.4). Every REST call and every new WebSocket attempt
 * goes through it. It owns the global rate-limit state ([RateLimitPolicy]), persists it, sends the
 * one probe after a cooldown, limits concurrency, shares identical in-flight requests, defers
 * non-essential calls when the used weight is high, retries transient failures and switches hosts
 * only on a connection-level failure.
 *
 * [scope] runs shared requests and the probe; it must outlive callers (the application scope).
 */
// One cohesive policy object: splitting the steps of one request across classes would scatter the spec §7.4 table.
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

    /** Restores a persisted cooldown at startup (spec §7.4); a pending probe is scheduled. */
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

    /** The REQUEST_WEIGHT limit read from `exchangeInfo.rateLimits`. */
    suspend fun setWeightLimit(limit: Int) = lock.withLock { weight.limit = limit }

    /** Sends [request], or shares the result of an identical one already in flight. */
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

    /** Admission for a new WebSocket (spec §7.4): restriction, rate limit, then the attempt budget. */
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
     * Reports how a socket on [host] ended. A refused handshake with 429/418 starts the global
     * cooldown; 403/451 and TLS block for the session. Returns why the stream must stay suspended,
     * or null if it may reconnect.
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

        /** Try again now (another host). */
        data object Again : Step

        /** Transient failure; counts against the retry budget. */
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

    /** The admission for one attempt, or null when there is no validated network. */
    private suspend fun admit(kind: RequestKind): Admission? {
        // Offline first, so waiting for the network never consumes a probe or a cooldown decision.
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
            permits.withPermit { http.get(host.rest + request.target) }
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
            // After a 429/418 the state is already a new cooldown, so this is a no-op there.
            onProbeResult(step is Step.Done && step.result is BinanceResult.Success && isServerTime(received.body))
        }
        // The probe is a single request: a transient failure is final for it.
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
        // The probe is a single request: it is never retried, and any failure doubles the cooldown.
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

    /** One coroutine waits out the cooldown, then sends the single `/time` probe (spec §7.4). */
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

    /** 1 s, then 2 s, each scaled by a random factor in [0.5, 1) (spec §7.4). */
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

/** `X-MBX-USED-WEIGHT-1M` bookkeeping (spec §7.4). Not thread-safe: the gateway holds its lock. */
internal class WeightTracker {
    var limit: Int = BINANCE_DEFAULT_WEIGHT_LIMIT_PER_MINUTE
    private var used = 0
    private var usedMinute = -1L

    fun record(response: HttpResponse, nowServerMillis: Long) {
        val header = response.header(HEADER_USED_WEIGHT)?.trim()?.toIntOrNull() ?: return
        used = header
        usedMinute = nowServerMillis / MILLIS_PER_MINUTE
    }

    /** How long a request of [kind] must wait; 0 to send now. A new minute resets the count. */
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
