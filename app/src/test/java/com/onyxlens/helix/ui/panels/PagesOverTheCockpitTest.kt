package com.onyxlens.helix.ui.panels

import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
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
import com.onyxlens.helix.ui.dashboard.DashboardScreen
import com.onyxlens.helix.ui.settings.ForgetAtSignOut
import com.onyxlens.helix.ui.settings.SettingsSection
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Media and Settings as pages of the panel. Home Space draws them with the same code. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
class PagesOverTheCockpitTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val auth = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) }
    private var saveFailure: Throwable? = null
    private val authManager = object : AuthManager by auth {
        override suspend fun updateConfig(config: AuthentikConfig) {
            saveFailure?.let { throw it }
            auth.updateConfig(config)
        }
    }
    private val client = FakeMoonlightStreamClient()
    private val core = TermixHost(id = 1L, name = "core", ip = "192.0.2.10")
    private val stream by lazy { StreamViewModel(client, FakeClipboardBridge()) }
    private val plezy = StubMediaHost("plezy", video = true)
    private val spotify = StubMediaHost("spotify", video = false)

    private fun item(name: String) = composeRule.onNode(isSelectable() and hasText(name))
    private fun isInFront(name: String) = composeRule.onNode(isSelectable() and isSelected() and hasText(name))

    private fun openSettings() {
        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithContentDescription("Close settings").assertExists()
    }

    private fun back() {
        // A press on the way in is not there for Back yet.
        composeRule.waitForIdle()
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    @Test
    fun aFailedSettingsSave_isShownOnce_inThePanelsHeader() {
        show()
        openSettings()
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
    fun aSignOut_closesTheSettings_andAWindowThatIsBuiltAgainKeepsThem() {
        val settings = SettingsState().apply { open(SettingsSection.SERVERS) }
        var signedIn by mutableStateOf(false)
        composeRule.setContent { ForgetAtSignOut(settings, signedIn) }
        composeRule.waitForIdle()
        signedIn = true
        composeRule.waitForIdle()
        assertTrue("not signed in yet is no sign-out", settings.isOpen)
        signedIn = false
        composeRule.waitForIdle()
        assertFalse(settings.isOpen)
    }

    @Test
    fun media_isAPlaceInThePanel_andBackGoesToWhereTheUserWas() {
        show()
        item("Workspace").performClick()
        item("Media").performClick()
        isInFront("Media").assertExists()
        isInFront("Workspace").assertDoesNotExist()
        composeRule.onNodeWithText("Plezy").assertExists()
        // A dialog would be a second root.
        composeRule.onNode(isRoot()).assertExists()
        // The place is taken already, so a second press changes nothing.
        item("Media").performClick()
        isInFront("Media").assertExists()

        back()
        composeRule.onNodeWithText("Plezy").assertDoesNotExist()
        isInFront("Workspace").assertExists()
    }

    @Test
    fun inHomeSpace_hidingMedia_stopsTheVideo() {
        show(xrPresent = true)
        composeRule.onNodeWithContentDescription("Media, hidden").performClick()
        composeRule.onNodeWithText("Plezy").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("plezy content").assertExists()
        composeRule.onNodeWithContentDescription("Media, shown").performClick()
        composeRule.waitForIdle()
        assertTrue("closing the Home Space media page stops the video", plezy.pauses > 0)
    }

    @Test
    fun leavingMedia_pausesOpenVideo() {
        show()
        item("Media").performClick()
        composeRule.onNodeWithText("Plezy").performClick()
        composeRule.waitForIdle()
        item("Workspace").performClick()
        composeRule.waitForIdle()
        assertTrue("leaving Media stops the video", plezy.pauses > 0)
    }

    @Test
    fun settings_coverTheArea_withNoItemOfTheBarSelected() {
        show()
        item("Workspace").performClick()
        openSettings()
        composeRule.onNode(isRoot()).assertExists()
        item("Workspace").assertExists()
        isInFront("Workspace").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("Close settings").performClick()
        composeRule.onNodeWithContentDescription("Close settings").assertDoesNotExist()
        isInFront("Workspace").assertExists()
    }

    @Test
    fun anItemOfTheBar_closesTheSettings() {
        show()
        openSettings()
        item("Workspace").performClick()
        composeRule.onNodeWithContentDescription("Close settings").assertDoesNotExist()
        isInFront("Workspace").assertExists()
    }

    @Test
    fun mediaSettings_goBackToMedia() {
        show()
        item("Media").performClick()
        composeRule.onNodeWithText("Media settings").performClick()
        composeRule.onNodeWithText("Plezy").assertDoesNotExist()
        composeRule.onNodeWithText("All settings").assertExists()
        // From the page to the list, and from there to Media.
        back()
        composeRule.onNodeWithContentDescription("Close settings").assertExists()
        back()
        composeRule.onNodeWithText("Plezy").assertExists()
    }

    @Test
    fun streamSettings_openStreamPage_andUnsavedTextAsksOnEveryDockWayOut() {
        stream.selectHost(core)
        show()
        composeRule.onNodeWithContentDescription("Stream settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("All settings").performClick()
        composeRule.onNode(isSelectable() and hasText("Servers")).performClick()
        composeRule.onNodeWithContentDescription("Termix").performTextReplacement("https://typed.example.com")
        composeRule.waitForIdle()

        // Dock area tab, dock Media, and header Alerts all ask before dropping typed text.
        for (wayOut in listOf(
            { item("Workspace").performClick() },
            { item("Media").performClick() },
            { composeRule.onNodeWithContentDescription("Alerts", substring = true).performClick() },
        )) {
            wayOut()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Leave without saving?").assertExists()
            composeRule.onNodeWithText("Keep editing").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("Close settings").assertExists()
        }

        item("Workspace").performClick()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Close settings").assertDoesNotExist()
        isInFront("Workspace").assertExists()
    }

    @Test
    fun overARunningStream_thePictureStaysTheSame_andThePcGetsNoKeys() {
        show()
        startStream()
        val picture = picture()
        assertNotNull(picture)
        for (open in listOf({ openSettings() }, { item("Media").performClick(); Unit })) {
            open()
            composeRule.waitForIdle()
            assertSame(picture, picture())
            client.lastSentInput = null
            composeRule.onRoot().performKeyInput { pressKey(Key.A) }
            composeRule.waitForIdle()
            assertNull("the page has the keys", client.lastSentInput)

            back()
            assertSame(picture, picture())
            composeRule.onRoot().performKeyInput { pressKey(Key.A) }
            composeRule.waitForIdle()
            assertTrue("the picture has them again", client.lastSentInput is StreamInputEvent.Key)
        }
    }

    @Test
    fun closingAPage_overTheLaunchScreen_doesNotStartAStream() {
        show()
        for (open in listOf({ openSettings() }, { item("Media").performClick(); Unit })) {
            open()
            back()
            composeRule.onRoot().performKeyInput { pressKey(Key.Enter) }
            composeRule.waitForIdle()
            assertEquals(0, client.connects)
        }
    }

    @Test
    fun withAStreamInTheBackground_closingAPageOverAnotherArea_putsTheKeysOnNothingInIt() {
        show()
        startStream()
        for (area in listOf("Workspace", "Terminal")) {
            item(area).performClick()
            for (open in listOf({ openSettings() }, { item("Media").performClick(); Unit })) {
                open()
                back()
                // Android gives them to the first thing in the window, which is in the dock.
                composeRule.onNode(isFocused()).assert(hasContentDescription("Stream status", substring = true))
            }
        }
    }

    @Test
    fun aStreamThatStartsUnderThePage_doesNotTakeTheKeys() {
        show()
        openSettings()
        startStream()
        composeRule.onRoot().performKeyInput { pressKey(Key.A) }
        composeRule.waitForIdle()
        assertNull(client.lastSentInput)
        assertNotNull(picture())
    }

    @Test
    fun signOut_leavesNoPageOpen() {
        show()
        openSettings()
        auth._sessionState.value = AuthSessionState()
        composeRule.onNodeWithContentDescription("Close settings").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Menu").assertDoesNotExist()

        auth._sessionState.value = AuthSessionState(isAuthenticated = true)
        composeRule.onNodeWithContentDescription("Menu").assertExists()
        composeRule.onNodeWithContentDescription("Close settings").assertDoesNotExist()
    }

    private fun startStream() {
        client._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
        )
        composeRule.waitForIdle()
    }

    private fun picture(): SurfaceView? = composeRule.runOnUiThread {
        find(composeRule.activity.window.decorView)
    }

    private fun find(view: View): SurfaceView? = when (view) {
        is SurfaceView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { find(view.getChildAt(it)) }
        else -> null
    }

    private fun show(xrPresent: Boolean = false) {
        val repo = FakeWorkspaceTreeRepository()
        val displays = DisplayBackendDetector(FakeSpatialProbe(xrPresent = xrPresent))
        val dashboard = DashboardViewModel(
            authManager = authManager,
            repository = FakeHomelabRepository().apply { _hosts.value = listOf(core) },
            displayBackendDetector = displays,
        )
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val workspace = WorkspaceViewModel(repo)
        val spatial = SpatialViewModel(displays).apply { detectDisplayBackend() }
        val media = MediaChooserHost(plezy = plezy, helix = spotify)
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalEmbeddedMediaHost provides media) {
                    DashboardScreen(
                        viewModel = dashboard,
                        terminalViewModel = terminal,
                        workspaceViewModel = workspace,
                        streamViewModel = stream,
                        spatialViewModel = spatial,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private class StubMediaHost(override val id: String, private val video: Boolean) : EmbeddedMediaHost {
        var pauses = 0
        override val providesOwnVideoSurface: Boolean get() = video

        @Composable
        override fun isAvailable(): Boolean = true

        @Composable
        override fun hasVideo(): Boolean = false

        @Composable
        override fun Content(state: EmbeddedMediaState, modifier: Modifier) = Text("$id content", modifier)

        override fun pauseVideo() {
            pauses++
        }
    }
}
