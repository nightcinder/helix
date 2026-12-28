package com.onyxlens.helix.ui.tree

import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.auth.AuthManager
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.core.model.StreamTransportMode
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
import com.onyxlens.helix.ui.cockpit.LocalEmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.MediaChooserHost
import com.onyxlens.helix.ui.parts.HelixMenuHost
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Media and Settings as tabs of Tree. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class TreeAsideTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val desktop = TermixHost(id = 20L, name = "desktop", ip = "192.0.2.20")
    private val auth = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) }
    private var saveFailure: Throwable? = null
    private val authManager = object : AuthManager by auth {
        override suspend fun updateConfig(config: AuthentikConfig) {
            saveFailure?.let { throw it }
            auth.updateConfig(config)
        }
    }
    private val client = FakeMoonlightStreamClient()
    private val tree = TreeViewModel(FakeWorkspaceTreeRepository())

    private fun activeKind() = tree.uiState.value.tabs.active?.kind

    @Test
    fun theTopBar_opensTheSettings_inATab() {
        show()
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.SETTINGS, activeKind())
        // A dialog would be a second root. The tab has the way out, so the page needs none.
        composeRule.onNode(isRoot()).assertExists()
        composeRule.onNodeWithContentDescription("Close settings").assertDoesNotExist()
        composeRule.onNode(isSelectable() and hasText("Servers")).assertExists()

        composeRule.onNodeWithContentDescription("Close Settings").performClick()
        composeRule.waitForIdle()
        assertNull(activeKind())
    }

    @Test
    fun aFailedSettingsSave_isShownOnce_andTheTreeBannerKeepsIt() {
        show()
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.onNode(isSelectable() and hasText("Servers")).performClick()
        composeRule
            .onNodeWithContentDescription("Termix")
            .performScrollTo()
            .performTextReplacement("https://new.example.com")
        saveFailure = IOException("disk full")
        composeRule.onNodeWithText("Save").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("The addresses are not saved. disk full").assertCountEquals(1)
        composeRule.onNodeWithContentDescription("Dismiss error").assertDoesNotExist()
    }

    @Test
    fun aFailedSettingsSave_withTheTreeStateHiddenOutsideFullSpace_isStillShownOnceByItsBanner() {
        tree.toggleTreeVisible()
        show()
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.onNode(isSelectable() and hasText("Servers")).performClick()
        composeRule
            .onNodeWithContentDescription("Termix")
            .performScrollTo()
            .performTextReplacement("https://new.example.com")
        saveFailure = IOException("disk full")
        composeRule.onNodeWithText("Save").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("The addresses are not saved. disk full").assertCountEquals(1)
    }

    @Test
    fun theMediaRow_opensMedia_andItsButtonTheMediaSettings() {
        show()
        composeRule.onNodeWithText("Media").performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.MEDIA, activeKind())
        composeRule.onNodeWithText("Plezy").assertExists()

        composeRule.onNodeWithText("Media settings").performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.SETTINGS, activeKind())
        composeRule.onNodeWithText("Plezy").assertDoesNotExist()
    }

    @Test
    fun overARunningStream_thePictureStaysTheSame_andThePcGetsNoKeys() {
        show()
        client._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
            targetHostIp = desktop.ip,
        )
        val stream = contentTab(TabKind.STREAM, hostId = desktop.id, hostName = "desktop")
        composeRule.runOnUiThread { tree.openTab(stream) }
        composeRule.waitForIdle()
        val picture = picture()
        assertNotNull(picture)

        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.waitForIdle()
        assertSame(picture, picture())
        client.lastSentInput = null
        composeRule.onRoot().performKeyInput { pressKey(Key.A) }
        composeRule.waitForIdle()
        assertNull("the page has the keys", client.lastSentInput)

        composeRule.runOnUiThread { tree.openTab(stream) }
        composeRule.waitForIdle()
        assertSame(picture, picture())
        composeRule.onRoot().performKeyInput { pressKey(Key.A) }
        composeRule.waitForIdle()
        assertTrue("the picture has them again", client.lastSentInput is StreamInputEvent.Key)
    }

    @Test
    fun withAStreamInTheBackground_closingSettingsOverAnotherTab_putsTheKeysOnNothingInIt() {
        show()
        client._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
            targetHostIp = desktop.ip,
        )
        composeRule.runOnUiThread {
            tree.openTab(contentTab(TabKind.STREAM, hostId = desktop.id, hostName = "desktop"))
            tree.openTab(contentTab(TabKind.FILES, hostId = desktop.id, hostName = "desktop"))
        }
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.onNodeWithContentDescription("Close Settings").performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.FILES, activeKind())
        // Android gives them to the first thing in the window, which is the filter over the hosts.
        composeRule.onNode(isFocused()).assert(hasSetTextAction())
    }

    @Test
    fun aNewTab_scrollsIntoSight_andSoDoesOneThatIsPicked() {
        show()
        val metrics = (1L..12L).map { contentTab(TabKind.METRICS, hostId = it, hostName = "machine $it") }
        composeRule.runOnUiThread { metrics.forEach(tree::openTab) }
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.onNodeWithContentDescription("Close Settings").assertIsDisplayed()

        composeRule.runOnUiThread { tree.openTab(metrics.first()) }
        composeRule.onNodeWithContentDescription("Close Settings").assertIsNotDisplayed()
        composeRule.onNodeWithContentDescription("Close ${metrics.first().title}").assertIsDisplayed()
    }

    @Test
    fun closingSettingsTabWithUnsavedText_asksFirst_andStreamSettingsOpensStreamPage() {
        show()
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.onNode(isSelectable() and hasText("Servers")).performClick()
        composeRule.onNodeWithContentDescription("Termix").performTextReplacement("https://typed.example.com")
        composeRule.waitForIdle()

        // Closing the Settings tab asks before losing typed text.
        composeRule.onNodeWithContentDescription("Close Settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        assertEquals(TabKind.SETTINGS, activeKind())

        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.SETTINGS, activeKind())

        // Opening another tab keeps Settings tab open; closing it asks and brings it to front.
        val streamTab = contentTab(TabKind.STREAM, hostId = desktop.id, hostName = desktop.name)
        composeRule.runOnUiThread { tree.openTab(streamTab) }
        composeRule.waitForIdle()
        assertEquals(TabKind.STREAM, activeKind())

        composeRule.onNodeWithContentDescription("Close Settings").performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.SETTINGS, activeKind())
        composeRule.onNodeWithText("Leave without saving?").assertExists()

        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.STREAM, activeKind())

        // Stream settings button opens Settings tab at the Stream page.
        composeRule.onNodeWithContentDescription("Stream settings").performClick()
        composeRule.waitForIdle()
        assertEquals(TabKind.SETTINGS, activeKind())
        composeRule.onNodeWithText("For desktop").assertExists()
    }

    private fun picture(): SurfaceView? = composeRule.runOnUiThread { find(composeRule.activity.window.decorView) }

    private fun find(view: View): SurfaceView? = when (view) {
        is SurfaceView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { find(view.getChildAt(it)) }
        else -> null
    }

    private fun show() {
        val displays = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(
            authManager = authManager,
            repository = FakeHomelabRepository().apply { _hosts.value = listOf(desktop) },
            displayBackendDetector = displays,
        )
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), FakeWorkspaceTreeRepository(), buffers)
        val stream = StreamViewModel(client, FakeClipboardBridge())
        val spatial = SpatialViewModel(displays)
        val media = MediaChooserHost(plezy = StubMediaHost("plezy", true), helix = StubMediaHost("spotify", false))
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalEmbeddedMediaHost provides media) {
                    HelixMenuHost {
                        HelixTreeApp(
                            dashboardViewModel = dashboard,
                            terminalViewModel = terminal,
                            streamViewModel = stream,
                            spatialViewModel = spatial,
                            treeViewModel = tree,
                            monitoringViewModel = null,
                            onDetachWindow = {},
                            onRequestFullSpace = {},
                            onRequestHomeSpace = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private class StubMediaHost(override val id: String, private val video: Boolean) : EmbeddedMediaHost {
        override val providesOwnVideoSurface: Boolean get() = video

        @Composable
        override fun isAvailable(): Boolean = true

        @Composable
        override fun hasVideo(): Boolean = false

        @Composable
        override fun Content(state: EmbeddedMediaState, modifier: Modifier) = Text("$id content", modifier)
    }
}
