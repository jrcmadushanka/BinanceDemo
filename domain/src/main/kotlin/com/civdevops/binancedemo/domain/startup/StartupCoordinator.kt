package com.civdevops.binancedemo.domain.startup

import com.civdevops.binancedemo.domain.config.ConfigRepository
import com.civdevops.binancedemo.domain.market.BINANCE_STARTUP_CHECK_TIMEOUT_MS
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.network.ConnectivityMonitor
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.session.SessionManager
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** The splash probe's classified result (spec §6.1). Every value but [Ok] shows a warning. */
sealed interface ProbeResult {
    data object Ok : ProbeResult

    data object NoInternet : ProbeResult

    data object CaptivePortal : ProbeResult

    /** DNS, timeout or server error: "Can't reach market data". */
    data object Unreachable : ProbeResult

    data object TlsFailure : ProbeResult

    /** [untilWall] is null while the single probe is still pending. */
    data class RateLimited(val untilWall: Long?) : ProbeResult

    /** 451 or 403. */
    data object Restricted : ProbeResult
}

/** `GET /api/v3/time`, classified. It also syncs the server clock. */
fun interface StartupProbe {
    suspend fun probe(): ProbeResult
}

/**
 * Where startup goes: Home with [profile], or Login when null. [warning] is null when all is well.
 * [recovery] is set when the local portfolio cannot be opened (spec §6.12): the recovery screen wins.
 */
data class StartupResult(val profile: Profile?, val warning: ProbeResult?, val recovery: RecoveryReason? = null)

/**
 * The splash steps of spec §6.1 that exist so far: activate the cached Remote Config, restore the
 * session and the Binance cooldown, read connectivity, then probe Binance when allowed. The whole run
 * is bounded by [timeoutMs]: a slow step never holds the user on the splash, it just becomes a
 * warning. The integrity check (Phase 6) joins here later.
 */
@Suppress("LongParameterList") // one dependency per startup step (spec §6.1)
class StartupCoordinator(
    private val session: SessionManager,
    private val config: ConfigRepository,
    private val connectivity: ConnectivityMonitor,
    private val rateLimit: StateFlow<RateLimitState>,
    private val restoreMarket: suspend () -> Unit,
    private val probe: StartupProbe,
    /** Step 2: activate the cached Remote Config (the fetch itself runs in the background). */
    private val prepareConfig: suspend () -> Unit = {},
    /** Step 1: open the encrypted database. */
    private val storage: LocalStorage = ReadyLocalStorage(),
) {
    private val timeoutMs: Long = BINANCE_STARTUP_CHECK_TIMEOUT_MS

    suspend fun run(): StartupResult = coroutineScope {
        // Step 1 comes first: until the encrypted database is open nothing can read the portfolio,
        // and a database that cannot be opened goes straight to the recovery screen.
        val storageOpen = async { storage.open() }
        val profile = async {
            if (storageOpen.await() is StorageStatus.NeedsRecovery) null else session.restore()
        }
        val warning = async {
            if (storageOpen.await() is StorageStatus.NeedsRecovery) return@async null
            val config = async { prepareConfig() }
            restoreMarket()
            // The probe decision reads PING_BINANCE_ON_START, so the cached config must be active first.
            config.await()
            check()
        }
        val finished = withTimeoutOrNull(timeoutMs) {
            val recovery = (storageOpen.await() as? StorageStatus.NeedsRecovery)?.reason
            StartupResult(profile.await(), warning.await(), recovery)
        }
        finished ?: StartupResult(
            profile = if (profile.isCompleted) profile.await() else null,
            warning = ProbeResult.Unreachable,
        ).also {
            // A slow open keeps going in the background; the app follows LocalStorage.status.
            profile.cancel()
            warning.cancel()
        }
    }

    /**
     * The connectivity and Binance check, also used by Retry on the warning sheet. An active cooldown
     * or a missing network is reported without sending anything (spec §6.1 step 6).
     */
    suspend fun check(): ProbeResult? {
        val network = connectivity.status.value
        val result = when {
            rateLimit.value != RateLimitState.Open -> ProbeResult.RateLimited(untilWall(rateLimit.value))
            network.captivePortal && !network.validated -> ProbeResult.CaptivePortal
            !network.validated -> ProbeResult.NoInternet
            !config.config.value.pingBinanceOnStart -> ProbeResult.Ok
            else -> probe.probe()
        }
        return result.takeUnless { it == ProbeResult.Ok }
    }

    private fun untilWall(state: RateLimitState): Long? = when (state) {
        is RateLimitState.CoolingDown -> state.untilWall
        is RateLimitState.Banned -> state.untilWall
        else -> null
    }
}
