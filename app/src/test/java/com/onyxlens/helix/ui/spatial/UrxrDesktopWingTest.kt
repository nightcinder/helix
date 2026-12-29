package com.onyxlens.helix.ui.spatial

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.model.HostPluginSettings
import com.onyxlens.helix.core.model.SelkiesHostSettings
import com.onyxlens.helix.core.model.TermixHost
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
import com.onyxlens.helix.ui.settings.LocalWindowSettings
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopSession
import com.onyxlens.helix.ui.state.DesktopViewModel
import com.onyxlens.helix.ui.state.FakeDesktopProxyFactory
import com.onyxlens.helix.ui.state.FakeSelkiesApi
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-mdpi")
class UrxrDesktopWingTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val edgeHost = TermixHost(
        id = 7,
        name = "edge-pc",
        ip = "192.0.2.70",
        pluginSettings = HostPluginSettings(SelkiesHostSettings(enableSelkies = true)),
    )

    private val api = FakeSelkiesApi()

    private val media = object : EmbeddedMediaHost {
        override val id: String = "test-media"
        override val providesOwnVideoSurface: Boolean = false

        @Composable
        override fun isAvailable(): Boolean = true

        @Composable
        override fun hasVideo(): Boolean = false

        @Composable
        override fun Content(state: EmbeddedMediaState, modifier: Modifier) {
            Box(modifier) { Text("media content") }
        }
    }

    private fun show(): DesktopViewModel {
        val repo = FakeWorkspaceTreeRepository()
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val workspace = WorkspaceViewModel(repo)
        val homelab = FakeHomelabRepository().apply { _hosts.value = listOf(edgeHost) }
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = homelab,
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        val desktop = DesktopViewModel(
            api,
            FakeDesktopProxyFactory(),
            FakeAuthManager(),
            CoroutineScope(Dispatchers.Unconfined),
        )
        val settings = SettingsState()
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalWindowSettings provides settings) {
                    UrxrExternalCockpit(
                        streamViewModel = stream,
                        terminalViewModel = terminal,
                        workspaceViewModel = workspace,
                        dashboardViewModel = dashboard,
                        mediaHost = media,
                        cursorController = null,
                        desktopViewModel = desktop,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        return desktop
    }

    @Test
    fun openingDesktopInCentreFromWingEdge_returnsWingAndShowsOneViewer() {
        val desktop = show()

        // The left wing's header is the first Edge choice; the right wing's is second.
        composeRule.onAllNodesWithText("Edge")[0].performClick()
        composeRule.waitUntil(5_000) {
            api.launches.isNotEmpty() && desktop.uiState.value.session(edgeHost.id) is DesktopSession.Ready
        }
        composeRule.waitForIdle()
        assertEquals(listOf(7L), api.launches)
        assertNull(desktop.uiState.value.activeHostId)
        composeRule.onAllNodesWithText("Desktop · edge-pc").assertCountEquals(1)

        composeRule.onNodeWithText("Open desktop").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(7L), api.launches)
        assertEquals(7L, desktop.uiState.value.activeHostId)
        composeRule.onAllNodesWithText("Desktop · edge-pc").assertCountEquals(1)
        composeRule.onNodeWithText("Edge · edge-pc").assertDoesNotExist()
        composeRule.onNodeWithText("Launch Edge").assertDoesNotExist()
    }
}
