package com.onyxlens.helix.ui.panels

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.monitoring.MonitoringRepository
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.assertButtonsInView
import com.onyxlens.helix.ui.cockpit.buttonSpan
import com.onyxlens.helix.ui.cockpit.dockWidths
import com.onyxlens.helix.ui.cockpit.drawnLabels
import com.onyxlens.helix.ui.house.LocalHouseEnabled
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val DISPLAY = "Android XR Spatial"

/**
 * The header with everything on, at every width. The window stays wide and the header gets less of it: what it shows
 * must follow from its own room. Native graphics, because only they measure text with a real font.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1600dp-h900dp-mdpi")
class HomeHeaderTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var widthDp by mutableIntStateOf(WIDEST_DP)
    private val client = FakeMoonlightStreamClient()
    private val tabs = listOf("Stream", "Terminal", "Workspace")
    private val buttons = tabs + listOf("Stream status", "Media", "Alerts, 12 active", "Switch to Full Space", "Menu")
    private val phoneButtons = listOf("Stream status", "Alerts, 12 active", "Menu")
    private val controls = listOf("Keys", "Clipboard", "Disconnect")
    private val phoneControls = listOf("Keyboard", "Keys", "Clipboard", "End")

    /** At every width from the narrowest panel of Home Space. */
    private fun assertAllInView(names: List<String>) = dockWidths(HOME_NARROWEST_DP, WIDEST_DP).forEach { width ->
        setWidth(width)
        composeRule.assertButtonsInView(names, width)
    }

    private fun setWidth(to: Int) {
        composeRule.runOnIdle { widthDp = to }
        composeRule.waitForIdle()
    }

    private fun startStream() {
        composeRule.runOnIdle {
            client._state.value = StreamConnectionState(
                status = StreamConnectionStatus.Connected,
                activeTransport = StreamTransportMode.DIRECT_UDP,
            )
        }
        composeRule.waitForIdle()
    }

    @Test
    fun idle_everythingIsInViewAtEveryWidth() {
        show(xr = true)
        assertAllInView(buttons)
    }

    @Test
    fun withHouseAsTheFourthTab_everythingIsInViewAtEveryWidth() {
        show(xr = true, house = true)
        assertAllInView(buttons + "House")
        startStream()
        assertAllInView(buttons + "House" + controls)
    }

    @Test
    fun withHouse_theDisplayShowsOnlyWhereItLeavesTheButtonsTheirRoom() {
        show(xr = true, house = true)
        // The width at which a fixed threshold once let the display push the last buttons out.
        setWidth(840)
        assertTrue(composeRule.drawnLabels(listOf("Full Space")).isEmpty())
        composeRule.assertButtonsInView(buttons + "House", 840)
        setWidth(WIDEST_DP)
        assertEquals(1, composeRule.drawnLabels(listOf(DISPLAY)).size)
        assertEquals(1, composeRule.drawnLabels(listOf("House")).size)
    }

    @Test
    fun streaming_everythingIsInViewAtEveryWidth() {
        show(xr = true)
        startStream()
        assertAllInView(buttons + controls)
    }

    @Test
    fun theLabelsOfTheDockGoFirst_thenThoseOfTheTabs_thenTheDisplay() {
        show(xr = true)
        val order = dockWidths(HOME_IN_ONE_ROW_DP, WIDEST_DP).reversed().map { width ->
            setWidth(width)
            val dock = composeRule.drawnLabels(listOf("Media", "Alerts", "Full Space")).size
            // The other names are also somewhere under the header.
            val tab = composeRule.drawnLabels(listOf("Workspace")).size
            val display = composeRule.drawnLabels(listOf(DISPLAY)).size
            Triple(dock, tab, display)
        }.distinct()
        assertEquals(listOf(Triple(3, 1, 1), Triple(0, 1, 1), Triple(0, 0, 1), Triple(0, 0, 0)), order)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun theHeaderOfASmallPhone_isInViewWhileAStreamRuns() {
        show(xr = false)
        startStream()
        composeRule.assertButtonsInView(phoneButtons + phoneControls, PHONE_NARROWEST_DP)
    }

    @Test
    fun theTabsStandAtTheStart_andTheButtonsAtTheEnd() {
        show(xr = true)
        assertTrue(composeRule.buttonSpan("Stream").start <= EDGE_DP)
        assertTrue(composeRule.buttonSpan("Menu").endInclusive >= WIDEST_DP - EDGE_DP)
        // The room is between the two, so the chip stands with the buttons.
        assertTrue(composeRule.buttonSpan("Stream status").start > WIDEST_DP / 2)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun onAPhone_theChipStandsAtTheStart_andTheButtonsAtTheEnd() {
        show(xr = false)
        assertTrue(composeRule.buttonSpan("Stream status").start <= EDGE_DP)
        assertTrue(composeRule.buttonSpan("Alerts, 12 active").start > PHONE_NARROWEST_DP / 2)
        assertTrue(composeRule.buttonSpan("Menu").endInclusive >= PHONE_NARROWEST_DP - EDGE_DP)
    }

    @Test
    fun theHeaderOfAPhone_isInViewFrom360() {
        show(xr = false)
        dockWidths(PHONE_NARROWEST_DP, WIDEST_DP).forEach { width ->
            setWidth(width)
            composeRule.assertButtonsInView(phoneButtons, width)
        }
        assertTrue(composeRule.drawnLabels(listOf(DISPLAY)).isEmpty())
    }

    private fun show(xr: Boolean, house: Boolean = false) {
        val repo = FakeWorkspaceTreeRepository()
        val displays = DisplayBackendDetector(FakeSpatialProbe(xrPresent = xr))
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository().apply {
                _hosts.value = listOf(TermixHost(id = 1L, name = "core", ip = "192.0.2.10"))
            },
            displayBackendDetector = displays,
        ).apply { detectDisplayBackend() }
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val workspace = WorkspaceViewModel(repo)
        val stream = StreamViewModel(client, FakeClipboardBridge())
        val spatial = SpatialViewModel(displays).apply { detectDisplayBackend() }
        val monitoring = MonitoringViewModel(TwelveAlerts)
        composeRule.setContent {
            CompositionLocalProvider(LocalEmbeddedMediaHost provides SomeMedia, LocalHouseEnabled provides house) {
                HelixTheme {
                    Box(Modifier.width(widthDp.dp)) {
                        HelixPanelsHost(
                            dashboardViewModel = dashboard,
                            terminalViewModel = terminal,
                            workspaceViewModel = workspace,
                            streamViewModel = stream,
                            spatialViewModel = spatial,
                            monitoringViewModel = monitoring,
                            initialArea = CockpitArea.STREAM,
                            onDetachWindow = {},
                            onRequestFullSpace = {},
                            onRequestHomeSpace = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private object TwelveAlerts : MonitoringRepository {
        private val twelve = MonitoringSnapshot(
            alerts = List(12) {
                MonitoringAlert("a$it", AlertSource.GRAFANA, AlertSeverity.WARNING, "Alert $it", "")
            },
            lastUpdatedEpochMs = 1L,
        )
        override val snapshot = MutableStateFlow(twelve)
        override val isLoading = MutableStateFlow(false)
        override suspend fun refresh(hosts: List<TermixHost>, wolDevices: List<WolDevice>) = Result.success(twelve)
        override fun clearData() = Unit
    }

    private object SomeMedia : EmbeddedMediaHost {
        override val id: String = "test"
        override val providesOwnVideoSurface: Boolean = false

        @Composable
        override fun isAvailable(): Boolean = true

        @Composable
        override fun hasVideo(): Boolean = false

        @Composable
        override fun Content(state: EmbeddedMediaState, modifier: Modifier) = Box(modifier) {}
    }

    private companion object {
        const val WIDEST_DP = 1600
        const val EDGE_DP = 24
        const val HOME_NARROWEST_DP = 480
        const val HOME_IN_ONE_ROW_DP = 600
        const val PHONE_NARROWEST_DP = 360
    }
}
