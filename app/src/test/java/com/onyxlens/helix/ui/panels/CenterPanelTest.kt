package com.onyxlens.helix.ui.panels

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeDisplayProbe
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.WakeState
import com.onyxlens.helix.ui.theme.HelixTheme
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The launch screen on top of what Termix knows about the PCs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h1600dp")
class CenterPanelTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val desk = TermixHost(
        id = 3,
        name = "desk",
        ip = "192.0.2.20",
        status = HostStatus.SLEEPING,
        os = "Windows 11",
    )
    private val nas = TermixHost(id = 2, name = "nas", ip = "192.0.2.30", status = HostStatus.ONLINE)
    private val repository = FakeHomelabRepository()
    private val client = FakeMoonlightStreamClient()

    private fun press(text: String) {
        composeRule.onNodeWithText(text).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun aSleepingPc_isPickedWokenAndStreamed() {
        repository._hosts.value = listOf(nas, desk)
        repository._wolDevices.value = listOf(WolDevice(id = 9, hostId = 3, name = "desk"))
        val dashboard = DashboardViewModel(FakeAuthManager(), repository, DisplayBackendDetector(FakeDisplayProbe()))
        val stream = StreamViewModel(client, FakeClipboardBridge())
        composeRule.setContent { HelixTheme { CenterPanel(stream, dashboard, monitoringViewModel = null) } }
        composeRule.waitForIdle()

        press("desk")
        press("Wake and start")

        assertEquals(3L, repository.wakeDeviceCalledWith?.third)
        assertEquals(desk.ip, client.lastConnectedConfig?.hostIp)
    }

    /** Helix goes into the background, and its screens stay composed. */
    @Test
    fun aWaitEnds_whenNobodySeesItAnyMore() {
        repository._hosts.value = listOf(desk)
        repository._wolDevices.value = listOf(WolDevice(id = 9, hostId = 3, name = "desk"))
        client.takesStreams = { false }
        val window = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        window.lifecycle.currentState = Lifecycle.State.RESUMED
        val dashboard = DashboardViewModel(FakeAuthManager(), repository, DisplayBackendDetector(FakeDisplayProbe()))
        val stream = StreamViewModel(client, FakeClipboardBridge())
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides window) {
                HelixTheme { CenterPanel(stream, dashboard, monitoringViewModel = null) }
            }
        }
        press("desk")
        press("Wake and start")
        assertTrue(stream.uiState.value.wake is WakeState.Waiting)

        composeRule.runOnIdle { window.lifecycle.currentState = Lifecycle.State.CREATED }
        ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS)
        assertNull(stream.uiState.value.wake)
    }
}
