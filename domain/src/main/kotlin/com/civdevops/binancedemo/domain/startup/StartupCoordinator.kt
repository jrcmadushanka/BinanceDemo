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

/** Result of the splash screen probe. Anything other than [Ok] shows a warning. */
sealed interface ProbeResult {
    data object Ok : ProbeResult

    data object NoInternet : ProbeResult

    data object CaptivePortal : ProbeResult

    /** DNS, timeout or server error ("Can't reach market data"). */
    data object Unreachable : ProbeResult

    data object TlsFailure : ProbeResult

    /** [untilWall] is null while the probe is still pending. */
    data class RateLimited(val untilWall: Long?) : ProbeResult

    /** HTTP 451 or 403. */
    data object Restricted : ProbeResult
}

/** Calls `GET /api/v3/time` and sorts the result. Also syncs the server clock. */
fun interface StartupProbe {
    suspend fun probe(): ProbeResult
}

/**
 * Where to go after startup: Home with [profile], or Login if it's null. [warning] is null if all
 * went fine. If [recovery] is set the local data can't be opened and the recovery screen takes
 * priority.
 */
data class StartupResult(val profile: Profile?, val warning: ProbeResult?, val recovery: RecoveryReason? = null)

/**
 * Runs the splash screen steps: activate cached Remote Config, restore the session and the Binance
 * cooldown, check connectivity, then ping Binance if we're allowed to. Everything has to finish
 * within [timeoutMs]. If something is slow we don't keep the user on the splash, it just turns into
 * a warning.
 */
@Suppress("LongParameterList") // one dependency per startup step
class StartupCoordinator(
    private val session: SessionManager,
    private val config: ConfigRepository,
    private val connectivity: ConnectivityMonitor,
    private val rateLimit: StateFlow<RateLimitState>,
    private val restoreMarket: suspend () -> Unit,
    private val probe: StartupProbe,
    /** Activates the cached Remote Config. The actual fetch runs in the background. */
    private val prepareConfig: suspend () -> Unit = {},
    private val storage: LocalStorage = ReadyLocalStorage(),
) {
    private val timeoutMs: Long = BINANCE_STARTUP_CHECK_TIMEOUT_MS

    suspend fun run(): StartupResult = coroutineScope {
        // Open the database first. Nothing can read the portfolio until it's open, and if it can't
        // be opened we go straight to the recovery screen.
        val storageOpen = async { storage.open() }
        val profile = async {
            if (storageOpen.await() is StorageStatus.NeedsRecovery) null else session.restore()
        }
        val warning = async {
            if (storageOpen.await() is StorageStatus.NeedsRecovery) return@async null
            val config = async { prepareConfig() }
            restoreMarket()
            // Whether we ping depends on PING_BINANCE_ON_START, so the cached config has to be
            // active first.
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
            // If opening is slow it keeps going in the background, the app watches
            // LocalStorage.status.
            profile.cancel()
            warning.cancel()
        }
    }

    /**
     * Connectivity + Binance check. Also used by the Retry button on the warning sheet. If there's
     * a cooldown or no network we report it without sending anything.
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
