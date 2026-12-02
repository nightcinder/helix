package com.onyxlens.helix.ui

import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.spatial.DisplayEnvironmentProbe
import com.onyxlens.helix.core.spatial.ExternalDisplayDescriptor
import com.onyxlens.helix.core.spatial.UsbDeviceDescriptor
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The display probe reads `PackageManager`, `UsbManager` and `DisplayManager`, which are binder calls into the
 * system server. Building a ViewModel happens on the main thread, so a probe in `init` blocks the frame on cold
 * start and on relaunch. MainActivity calls [SpatialViewModel.detectDisplayBackend] on a background dispatcher
 * instead; this test keeps the probe out of the constructors.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DisplayProbeConstructionTest {

    private class CountingProbe : DisplayEnvironmentProbe {
        var probes = 0

        override fun hasSystemFeature(featureName: String): Boolean {
            probes++
            return false
        }

        override fun connectedUsbDevices(): List<UsbDeviceDescriptor> {
            probes++
            return emptyList()
        }

        override fun externalPresentationDisplays(): List<ExternalDisplayDescriptor> {
            probes++
            return emptyList()
        }
    }

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun constructingViewModelsDoesNotProbeDisplayBackend() = runTest {
        val probe = CountingProbe()
        val detector = DisplayBackendDetector(probe)

        val spatialViewModel = SpatialViewModel(detector)
        DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository(),
            displayBackendDetector = detector,
        )
        advanceUntilIdle()

        assertEquals(
            "constructing a ViewModel must not probe UsbManager/DisplayManager; that is main-thread binder IPC",
            0,
            probe.probes,
        )

        spatialViewModel.detectDisplayBackend()
        assertTrue("an explicit detectDisplayBackend() call still probes", probe.probes > 0)
    }
}
