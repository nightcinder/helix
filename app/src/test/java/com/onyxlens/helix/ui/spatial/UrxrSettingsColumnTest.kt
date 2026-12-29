package com.onyxlens.helix.ui.spatial

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTransportMode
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
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** On the glasses Settings take the right column from the stream or a video. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-mdpi")
class UrxrSettingsColumnTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val client = FakeMoonlightStreamClient()
    private val settings = SettingsState()
    private val media = VideoHost()
    private val cursor = UrxrCursorController(onStreamInput = {}, onTerminalInput = {}, onTerminalSpecialKey = {})

    private fun wingTab(label: String) = composeRule.onNode(
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText(label),
    )

    private fun targetAt(x: Float): UrxrPointerTarget {
        composeRule.waitForIdle()
        return composeRule.runOnUiThread {
            cursor.moveTo(x, MIDDLE_Y)
            cursor.state.value.pointerTarget
        }
    }

    @Test
    fun settingsBesideAStreamAndVideo_keepTheStreamPointer_andTakeTheRightColumn() {
        show()
        client._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
        )
        composeRule.waitForIdle()
        media.playing = true
        // The video stays in its own panel while Moonlight keeps the centre.
        assertEquals(UrxrPointerTarget.MOONLIGHT, targetAt(CENTER_COLUMN_X))

        composeRule.runOnUiThread { settings.open() }
        assertEquals(UrxrPointerTarget.MOONLIGHT, targetAt(CENTER_COLUMN_X))
        assertEquals(UrxrPointerTarget.HELIX_UI, targetAt(RIGHT_COLUMN_X))

        composeRule.runOnUiThread { settings.leave() }
        assertEquals(UrxrPointerTarget.MOONLIGHT, targetAt(CENTER_COLUMN_X))
    }

    @Test
    fun settingsInPlaceOfMedia_pauseTheVideo() {
        show()
        media.playing = true
        composeRule.waitForIdle()
        assertTrue(media.playing)

        composeRule.runOnUiThread { settings.open() }
        composeRule.waitForIdle()
        assertEquals(false, media.playing)
    }

    @Test
    fun hidingMedia_pausesTheVideo() {
        show()
        media.playing = true
        composeRule.waitForIdle()
        assertTrue(media.playing)

        composeRule.onNodeWithContentDescription("Workspace, hidden").performClick()
        composeRule.waitForIdle()
        assertEquals(false, media.playing)
    }

    @Test
    fun aStreamThatStartsWhileMediaIsExpanded_givesTheCentreBack() {
        show()
        composeRule.onNodeWithText("Enlarge").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-CENTER").assertExists()

        client._state.value = StreamConnectionState(status = StreamConnectionStatus.Connecting)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-CENTER").assertDoesNotExist()
        composeRule.onNodeWithText("video-COMPACT").assertExists()
    }

    @Test
    fun choosingMediaInTheLeftWing_keepsTheVideoPlaying_andDoesNotResetMediaState() {
        show()
        media.playing = true
        composeRule.waitForIdle()
        assertTrue(media.playing)

        wingTab("Media").performClick()
        composeRule.waitForIdle()
        assertTrue("moving Media into the left wing keeps the video playing", media.playing)
        composeRule.onAllNodesWithText("video-COMPACT").assertCountEquals(1)
        composeRule.onNodeWithText("Expand").assertDoesNotExist()

        // The column state was kept: returning the wing to Terminal brings Media back to its column, still playing.
        wingTab("Terminal").performClick()
        composeRule.waitForIdle()
        assertTrue(media.playing)
        composeRule.onAllNodesWithText("video-COMPACT").assertCountEquals(1)
        composeRule.onNodeWithText("Expand").assertExists()
    }

    @Test
    fun hidingTheLeftWingWhileMediaIsInIt_pausesTheVideo() {
        show()
        media.playing = true
        composeRule.waitForIdle()
        wingTab("Media").performClick()
        composeRule.waitForIdle()
        assertTrue(media.playing)

        composeRule.onNodeWithContentDescription("Terminal, shown").performClick()
        composeRule.waitForIdle()
        assertFalse("hiding the wing hides Media, so the video pauses", media.playing)
        composeRule.onNodeWithText("video-COMPACT").assertDoesNotExist()
    }

    @Test
    fun backWhileMediaIsInTheLeftWing_leavesTheHiddenColumnStateAlone() {
        show()
        composeRule.onNodeWithText("Enlarge").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-CENTER").assertExists()

        wingTab("Media").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertExists()

        // Back must not consume the column state hidden behind the wing.
        composeRule.runOnUiThread { cursor.performBack() }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { cursor.performBack() }
        composeRule.waitForIdle()

        wingTab("Terminal").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-CENTER").assertExists()
    }

    @Test
    fun mediaDock_showsLeftWingMediaHiddenByTerminalDock_onFirstPress() {
        show()
        wingTab("Media").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertExists()

        composeRule.onNodeWithContentDescription("Terminal, shown").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertDoesNotExist()

        // The Media dock is unlit while the wing is hidden; one press shows Media again.
        composeRule.onNodeWithContentDescription("Media, hidden").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertExists()
        composeRule.onNodeWithContentDescription("Media, shown").assertExists()

        // A second press turns Media off again.
        composeRule.onNodeWithContentDescription("Media, shown").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertDoesNotExist()
    }

    @Test
    fun mediaDock_showsHiddenLeftWingMedia_withRightWingEdge_onFirstPress() {
        show()
        wingTab("Media").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertExists()

        // Hide the left wing that holds Media, then put Edge in the right wing.
        composeRule.onNodeWithContentDescription("Terminal, shown").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertDoesNotExist()
        wingTab("Edge").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Edge is not available").assertExists()

        // The Media dock is unlit; one press shows the Media column instead of leaving the Edge wing drawn.
        composeRule.onNodeWithContentDescription("Media, hidden").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertExists()
        composeRule.onNodeWithContentDescription("Media, shown").assertExists()
        composeRule.onNodeWithText("Edge is not available").assertDoesNotExist()

        // A second press turns Media off; the kept hidden Edge slot returns to the right wing.
        composeRule.onNodeWithContentDescription("Media, shown").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Media, hidden").assertExists()
        composeRule.onNodeWithText("Edge is not available").assertExists()
    }

    @Test
    fun mediaDock_showsRightWingMediaCoveredBySettings_onFirstPress() {
        show()
        // Turn the compact column off so the right wing shows its own header.
        composeRule.onNodeWithContentDescription("Media, shown").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertDoesNotExist()

        // The left wing header's Media tab is first; the right wing header's is second.
        composeRule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText("Media"),
        )[1].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertExists()

        composeRule.runOnUiThread { settings.open() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("Media, hidden").performClick()
        composeRule.waitForIdle()
        assertFalse(settings.isOpen)
        composeRule.onNodeWithText("video-COMPACT").assertExists()
    }

    @Test
    fun backWhileMediaIsInTheHiddenLeftWing_leavesTheHiddenColumnStateAlone() {
        show()
        wingTab("Media").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Terminal, shown").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertDoesNotExist()

        // Back must not consume the column state hidden behind the wing.
        composeRule.runOnUiThread { cursor.performBack() }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { cursor.performBack() }
        composeRule.waitForIdle()

        // Show the wing and return it to Terminal: Media comes back in its preserved column state.
        composeRule.onNodeWithContentDescription("Terminal, hidden").performClick()
        composeRule.waitForIdle()
        wingTab("Terminal").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertExists()
    }

    @Test
    fun choosingEdgeInTheLeftWing_pausesTheVideo_andShowsTheEdgeWingState() {
        show()
        media.playing = true
        composeRule.waitForIdle()
        assertTrue(media.playing)

        wingTab("Edge").performClick()
        composeRule.waitForIdle()
        assertFalse("Edge replaces Media on screen, so the video pauses", media.playing)
        composeRule.onNodeWithText("Edge is not available").assertExists()
    }

    @Test
    fun expandingCompactMediaDuringAStream_doesNothing_andAfterTheStreamMediaStaysCompact() {
        show()
        client._state.value = StreamConnectionState(status = StreamConnectionStatus.Connecting)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Expand").assertDoesNotExist()

        // Even a host that still offers Enlarge must not queue a centre takeover during the stream.
        composeRule.onNodeWithText("Enlarge").performClick()
        composeRule.waitForIdle()
        client._state.value = StreamConnectionState(status = StreamConnectionStatus.Disconnected)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-COMPACT").assertExists()
        composeRule.onNodeWithText("video-CENTER").assertDoesNotExist()

        // Once the stream has ended, Expand works normally.
        composeRule.onNodeWithText("Expand").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-CENTER").assertExists()
    }

    @Test
    fun closingTheVideoPage_whileExpanded_givesTheCentreBack() {
        show()
        media.page = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Enlarge").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-CENTER").assertExists()

        media.page = false
        composeRule.waitForIdle()
        composeRule.onNodeWithText("video-CENTER").assertDoesNotExist()
        composeRule.onNodeWithText("video-COMPACT").assertExists()
    }

    private fun show() {
        val repo = FakeWorkspaceTreeRepository()
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val stream = StreamViewModel(client, FakeClipboardBridge())
        val workspace = WorkspaceViewModel(repo)
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository(),
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        cursor.setViewportSize(RIGHT_COLUMN_X * 2, MIDDLE_Y * 2)
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalWindowSettings provides settings) {
                    UrxrExternalCockpit(
                        streamViewModel = stream,
                        terminalViewModel = terminal,
                        workspaceViewModel = workspace,
                        dashboardViewModel = dashboard,
                        initialMediaOpen = true,
                        mediaHost = media,
                        cursorController = cursor,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private class VideoHost : EmbeddedMediaHost {
        var playing by mutableStateOf(false)
        var page by mutableStateOf(false)
        override val id: String = "video"
        override val providesOwnVideoSurface: Boolean = true
        override val pageOpen: Boolean get() = page

        @Composable
        override fun isAvailable(): Boolean = true

        @Composable
        override fun hasVideo(): Boolean = playing

        @Composable
        override fun Content(state: EmbeddedMediaState, modifier: Modifier) {
            Box(modifier) {
                Text("video-${state.placement}")
                if (state.placement == com.onyxlens.helix.ui.cockpit.MediaPlacement.COMPACT) {
                    Text("Enlarge", Modifier.clickable { state.onToggleExpand() })
                }
            }
        }

        override fun pauseVideo() {
            playing = false
        }
    }

    private companion object {
        const val CENTER_COLUMN_X = 960f
        const val RIGHT_COLUMN_X = 1700f
        const val MIDDLE_Y = 540f
    }
    @Test
    fun mediaDock_pressedWhileRightWingEdgeCoveredBySettings_replacesEdgeWithMediaWing() {
        show()
        composeRule.onNodeWithContentDescription("Media, shown").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Edge")[1].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Edge is not available").assertExists()

        composeRule.runOnUiThread { settings.open() }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Media, hidden").performClick()
        composeRule.waitForIdle()
        assertFalse(settings.isOpen)
        composeRule.onNodeWithText("video-COMPACT").assertExists()
        composeRule.onNodeWithText("Expand").assertDoesNotExist()
        composeRule.onNodeWithText("Edge is not available").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Media, shown").assertExists()
    }

    @Test
    fun mediaDock_pressedWhileRightWingShowsEdge_bringsMediaIntoTheWing() {
        show()
        // Leave the floating media compact view so the right wing shows Workspace with its own slot header.
        composeRule.onNodeWithContentDescription("Workspace", substring = true).performClick()
        composeRule.waitForIdle()
        // The left wing also offers Edge; the right wing's header choice is the last one.
        composeRule.onAllNodesWithText("Edge")[1].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Edge is not available").assertExists()

        composeRule.onNodeWithContentDescription("Media", substring = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Edge is not available").assertDoesNotExist()
        composeRule.onNodeWithText("video-COMPACT").assertExists()
    }

}
