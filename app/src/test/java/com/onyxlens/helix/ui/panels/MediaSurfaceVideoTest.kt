package com.onyxlens.helix.ui.panels

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.lifecycleScope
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
import com.onyxlens.helix.ui.cockpit.MediaPlacement
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import com.onyxlens.helix.ui.tree.TabContent
import com.onyxlens.helix.ui.tree.TabEnv
import com.onyxlens.helix.ui.tree.TabKind
import com.onyxlens.helix.ui.tree.contentTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Home Space Media cover and the Tree Media tab pass video capability through to the host. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1600dp-h900dp")
class MediaSurfaceVideoTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private class RecordingMediaHost(private val video: Boolean) : EmbeddedMediaHost {
        var lastState: EmbeddedMediaState? = null
        override val id: String = if (video) "video" else "music"
        override val providesOwnVideoSurface: Boolean = false

        @Composable
        override fun isAvailable(): Boolean = true

        @Composable
        override fun hasVideo(): Boolean = video

        @Composable
        override fun Content(state: EmbeddedMediaState, modifier: Modifier) {
            lastState = state
            Text("${id} canPlay=${state.canPlayVideo} hasVideo=${state.hasVideo}", modifier)
        }
    }

    @Test
    fun homeSpaceMediaCover_withAVideoHost_allowsVideoPlayback() {
        val host = RecordingMediaHost(video = true)
        showHomeSpace(host)
        composeRule.onNodeWithContentDescription("Media, hidden").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("video canPlay=true hasVideo=true").assertIsDisplayed()
        val state = host.lastState!!
        assertEquals(MediaPlacement.COMPACT, state.placement)
        assertEquals(true, state.canPlayVideo)
        assertEquals(true, state.hasVideo)
        assertFalse(state.canResize)
    }

    @Test
    fun homeSpaceMediaCover_withAMusicOnlyHost_keepsVideoOff() {
        val host = RecordingMediaHost(video = false)
        showHomeSpace(host)
        composeRule.onNodeWithContentDescription("Media, hidden").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("music canPlay=true hasVideo=false").assertIsDisplayed()
        val state = host.lastState!!
        assertEquals(false, state.hasVideo)
        assertEquals(true, state.canPlayVideo)
    }

    @Test
    fun treeMediaTab_withAVideoHost_allowsVideoPlayback() {
        val host = RecordingMediaHost(video = true)
        showTreeMediaTab(host)

        composeRule.onNodeWithText("video canPlay=true hasVideo=true").assertIsDisplayed()
        val state = host.lastState!!
        assertEquals(MediaPlacement.COMPACT, state.placement)
        assertEquals(true, state.canPlayVideo)
        assertEquals(true, state.hasVideo)
        assertFalse(state.canResize)
    }

    @Test
    fun treeMediaTab_withAMusicOnlyHost_keepsVideoOff() {
        val host = RecordingMediaHost(video = false)
        showTreeMediaTab(host)

        composeRule.onNodeWithText("music canPlay=true hasVideo=false").assertIsDisplayed()
        val state = host.lastState!!
        assertEquals(false, state.hasVideo)
        assertEquals(true, state.canPlayVideo)
    }

    private fun showHomeSpace(host: EmbeddedMediaHost) {
        val displays = DisplayBackendDetector(FakeSpatialProbe(xrPresent = true))
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository(),
            displayBackendDetector = displays,
        ).apply { detectDisplayBackend() }
        val repo = FakeWorkspaceTreeRepository()
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val workspace = WorkspaceViewModel(repo)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val spatial = SpatialViewModel(displays).apply { detectDisplayBackend() }
        composeRule.setContent {
            CompositionLocalProvider(LocalEmbeddedMediaHost provides host) {
                HelixTheme {
                    HelixPanelsHost(
                        dashboardViewModel = dashboard,
                        terminalViewModel = terminal,
                        workspaceViewModel = workspace,
                        streamViewModel = stream,
                        spatialViewModel = spatial,
                        initialArea = CockpitArea.STREAM,
                        onDetachWindow = {},
                        onRequestFullSpace = {},
                        onRequestHomeSpace = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun showTreeMediaTab(host: EmbeddedMediaHost) {
        val repo = FakeWorkspaceTreeRepository()
        val tree = TreeViewModel(repo)
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository(),
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val env = TabEnv(
            tree = tree,
            treeState = tree.uiState.value,
            terminal = terminal,
            stream = stream,
            dashboard = dashboard,
            dashboardState = dashboard.uiState.value,
            onCloseTab = {},
            onShowStream = {},
            monitoring = null,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalEmbeddedMediaHost provides host) {
                HelixTheme { TabContent(contentTab(TabKind.MEDIA), env) }
            }
        }
        composeRule.waitForIdle()
    }
}
