package com.civdevops.binancedemo.domain.startup

import com.civdevops.binancedemo.domain.config.AppConfig
import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import com.civdevops.binancedemo.domain.market.BINANCE_STARTUP_CHECK_TIMEOUT_MS
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.network.ConnectivityMonitor
import com.civdevops.binancedemo.domain.network.NetworkStatus
import com.civdevops.binancedemo.domain.network.NetworkTransport
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.testing.FakeAuthRepository
import com.civdevops.binancedemo.domain.testing.FakeClock
import com.civdevops.binancedemo.domain.testing.FakeLocalStorage
import com.civdevops.binancedemo.domain.testing.InMemoryProfileRepository
import com.civdevops.binancedemo.domain.testing.InMemorySessionStore
import com.civdevops.binancedemo.domain.testing.SequentialIdGenerator
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Spec §6.1 startup and §11.1 `StartupCoordinator`. */
class StartupCoordinatorTest {

    private val online = NetworkStatus(true, true, false, false, NetworkTransport.WIFI)
    private val network = MutableStateFlow(online)
    private val rateLimit = MutableStateFlow<RateLimitState>(RateLimitState.Open)
    private val config = StaticConfigRepository()
    private val profiles = InMemoryProfileRepository()
    private val session =
        SessionManager(
            InMemorySessionStore(),
            profiles,
            config,
            SequentialIdGenerator(),
            FakeClock(),
            FakeAuthRepository(),
        )
    private var probes = 0
    private var marketRestored = false
    private var probeResult: suspend () -> ProbeResult = { ProbeResult.Ok }
    private var prepareConfig: suspend () -> Unit = {}
    private val storage = FakeLocalStorage()

    private fun TestScope.coordinator() = StartupCoordinator(
        session = session,
        config = config,
        connectivity = object : ConnectivityMonitor {
            override val status = network
        },
        rateLimit = rateLimit,
        restoreMarket = { marketRestored = true },
        probe = {
            probes++
            probeResult()
        },
        prepareConfig = { prepareConfig() },
        storage = storage,
    )

    @Test
    fun theDatabase_isOpenedFirst_beforeTheSessionIsRestored() = runTest {
        val order = mutableListOf<String>()
        storage.beforeOpen = { order += "open" }
        session.startDemo()

        val result = coordinator().run()

        assertEquals(listOf("open"), order)
        assertEquals(1, storage.opens)
        assertEquals(ProfileType.DEMO, result.profile?.type)
        assertNull(result.recovery)
    }

    @Test
    fun aDatabaseThatCannotBeOpened_goesToRecovery_andNothingElseRuns() = runTest {
        session.startDemo()
        storage.result = StorageStatus.NeedsRecovery(RecoveryReason.KEY_UNAVAILABLE)

        val result = coordinator().run()

        assertEquals(StartupResult(profile = null, warning = null, recovery = RecoveryReason.KEY_UNAVAILABLE), result)
        assertEquals("no probe while the portfolio cannot be read", 0, probes)
        assertEquals(false, marketRestored)
    }

    @Test
    fun theCachedConfig_isActivatedBeforeTheProbeDecision() = runTest {
        // The cached remote config turns the startup ping off (spec §6.1 steps 2 and 6).
        prepareConfig = {
            delay(500)
            config.update(AppConfig(pingBinanceOnStart = false))
        }

        val result = coordinator().run()

        assertEquals(StartupResult(profile = null, warning = null), result)
        assertEquals("no ping: the activated config said so", 0, probes)
    }

    @Test
    fun aSlowConfigActivation_isStillBoundedByTheStartupTimeout() = runTest {
        prepareConfig = { awaitCancellation() }

        val result = coordinator().run()

        assertEquals(ProbeResult.Unreachable, result.warning)
        assertEquals(BINANCE_STARTUP_CHECK_TIMEOUT_MS, currentTime)
    }

    @Test
    fun aHealthyStart_hasNoWarning_andNoProfileUntilSignIn() = runTest {
        val result = coordinator().run()

        assertEquals(StartupResult(profile = null, warning = null), result)
        assertEquals(1, probes)
        assertEquals("the cooldown is restored first", true, marketRestored)
    }

    @Test
    fun aRestoredSession_goesStraightHome() = runTest {
        val profile = session.startDemo()

        assertEquals(profile, coordinator().run().profile)
    }

    @Test
    fun eachProbeFailure_becomesItsWarning() = runTest {
        val failures = listOf(
            ProbeResult.Unreachable,
            ProbeResult.TlsFailure,
            ProbeResult.Restricted,
            ProbeResult.RateLimited(42L),
        )
        failures.forEach { failure ->
            probeResult = { failure }
            assertEquals(failure, coordinator().run().warning)
        }
    }

    @Test
    fun offline_orBehindAPortal_isReportedWithoutAProbe() = runTest {
        network.value = NetworkStatus.OFFLINE
        assertEquals(ProbeResult.NoInternet, coordinator().run().warning)

        network.value = online.copy(validated = false, captivePortal = true)
        assertEquals(ProbeResult.CaptivePortal, coordinator().run().warning)

        assertEquals(0, probes)
    }

    @Test
    fun anActiveCooldown_isReportedWithoutAProbe() = runTest {
        rateLimit.value = RateLimitState.CoolingDown(1, 1_700_000_000_000, 1)
        assertEquals(ProbeResult.RateLimited(1_700_000_000_000), coordinator().run().warning)

        rateLimit.value = RateLimitState.ProbeRequired(1, banned = false, probeInFlight = false)
        assertEquals(ProbeResult.RateLimited(null), coordinator().run().warning)

        assertEquals(0, probes)
    }

    @Test
    fun theProbe_isSkippedWhenTheFlagIsOff() = runTest {
        config.update(AppConfig(pingBinanceOnStart = false))

        assertNull(coordinator().run().warning)
        assertEquals(0, probes)
    }

    @Test
    fun aSlowProbe_movesOnAfterThreeSeconds_asUnreachable() = runTest {
        probeResult = { awaitCancellation() }
        val profile = session.startDemo()

        val result = coordinator().run()

        assertEquals(StartupResult(profile, ProbeResult.Unreachable), result)
        assertEquals(3_000L, currentTime)
    }

    @Test
    fun aSlowSessionRestore_alsoMovesOn_toLogin() = runTest {
        val slow = StartupCoordinator(
            session = session,
            config = config,
            connectivity = object : ConnectivityMonitor {
                override val status = network
            },
            rateLimit = rateLimit,
            restoreMarket = { delay(10_000) },
            probe = { ProbeResult.Ok },
        )

        val result = slow.run()

        assertEquals(3_000L, currentTime)
        assertNull(result.profile)
        assertEquals(ProbeResult.Unreachable, result.warning)
    }

    @Test
    fun retry_runsTheCheckAgain_andRespectsTheCooldown() = runTest {
        probeResult = { ProbeResult.Unreachable }
        val coordinator = coordinator()
        assertEquals(ProbeResult.Unreachable, coordinator.check())

        probeResult = { ProbeResult.Ok }
        assertNull(coordinator.check())

        rateLimit.value = RateLimitState.Banned(1, 99, 1)
        assertEquals(ProbeResult.RateLimited(99), coordinator.check())
        assertEquals(2, probes)
    }
}
