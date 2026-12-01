package com.civdevops.binancedemo.feature.security

import com.civdevops.binancedemo.core.testing.MainDispatcherRule
import com.civdevops.binancedemo.core.testing.fakes.InMemoryUiSettings
import com.civdevops.binancedemo.domain.config.AppConfig
import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import com.civdevops.binancedemo.domain.security.DeviceRisk
import com.civdevops.binancedemo.domain.security.DeviceRiskDetector
import com.civdevops.binancedemo.domain.security.RiskSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Spec §6.14 banner rules through the ViewModel: root shows it, emulator-only does not, dismissal sticks. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeviceRiskViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val settings = InMemoryUiSettings()
    private val config = StaticConfigRepository()
    private var detections = 0

    private fun TestScope.viewModel(
        detector: DeviceRiskDetector,
        version: Long = 3,
        scope: CoroutineScope = backgroundScope,
    ): DeviceRiskViewModel {
        val counting = DeviceRiskDetector {
            detections++
            detector.detect()
        }
        val vm = DeviceRiskViewModel(DeviceRiskState(scope, counting), config, settings, AppVersion(version))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        runCurrent()
        return vm
    }

    private fun detects(vararg signals: RiskSignal) = DeviceRiskDetector { DeviceRisk(signals.toSet()) }

    @Test
    fun aRootSignal_showsTheBanner_andSettingsListsIt() = runTest {
        val vm = viewModel(detects(RiskSignal.SU_BINARY))

        assertTrue(vm.state.value.bannerVisible)
        assertEquals(setOf(RiskSignal.SU_BINARY), vm.state.value.signals)
    }

    @Test
    fun emulatorOnly_isListedButHasNoBanner() = runTest {
        val vm = viewModel(detects(RiskSignal.EMULATOR, RiskSignal.TEST_KEYS))

        assertFalse(vm.state.value.bannerVisible)
        assertEquals(setOf(RiskSignal.EMULATOR, RiskSignal.TEST_KEYS), vm.state.value.signals)
    }

    @Test
    fun aDismissal_staysForThisVersion_andComesBackForTheNext() = runTest {
        val vm = viewModel(detects(RiskSignal.SU_BINARY), version = 3)
        vm.dismissBanner()
        runCurrent()
        assertFalse(vm.state.value.bannerVisible)
        assertEquals(3L, settings.riskBannerDismissedVersion.value)

        // A relaunch of the same version keeps it dismissed; an update shows it again.
        assertFalse(viewModel(detects(RiskSignal.SU_BINARY), version = 3).state.value.bannerVisible)
        assertTrue(viewModel(detects(RiskSignal.SU_BINARY), version = 4).state.value.bannerVisible)
    }

    @Test
    fun theFlag_hidesTheBanner_butNotTheSettingsList() = runTest {
        config.update(AppConfig(enableDeviceRiskWarning = false))
        val vm = viewModel(detects(RiskSignal.SU_BINARY))

        assertFalse(vm.state.value.bannerVisible)
        assertFalse(vm.state.value.enabled)
        assertEquals(setOf(RiskSignal.SU_BINARY), vm.state.value.signals)
    }

    @Test
    fun aFailingCheck_meansNothingFound() = runTest {
        val vm = viewModel(DeviceRiskDetector { error("no access") })

        assertEquals(emptySet<RiskSignal>(), vm.state.value.signals)
        assertFalse(vm.state.value.bannerVisible)
    }

    @Test
    fun detection_runsOncePerProcess() = runTest {
        val state = DeviceRiskState(backgroundScope) {
            detections++
            DeviceRisk.NONE
        }
        assertNull(state.risk.value)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { state.risk.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { state.risk.collect {} }
        runCurrent()

        assertEquals(DeviceRisk.NONE, state.risk.value)
        assertEquals(1, detections)
    }
}
