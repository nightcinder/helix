package com.onyxlens.helix.ui.spatial

import android.app.Dialog
import android.content.Context
import android.hardware.display.DisplayManager
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.onyxlens.helix.R
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.DockerContainer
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
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager

/** The cockpit asks its window's dispatcher whether a menu or page is open. A BackHandler has to end up there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UrxrBackHandlerTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var workspace: WorkspaceViewModel

    @Test
    fun backHandlerInASecondWindow_isSeenByThatWindowsOwner() {
        var menuOpen by mutableStateOf(false)
        val owner = composeRule.runOnUiThread { showWindow { if (menuOpen) BackHandler { menuOpen = false } } }
        composeRule.waitForIdle()
        assertFalse(owner.onBackPressedDispatcher.hasEnabledCallbacks())

        menuOpen = true
        composeRule.waitForIdle()
        assertTrue(owner.onBackPressedDispatcher.hasEnabledCallbacks())

        composeRule.runOnUiThread { owner.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(false, menuOpen)
        assertFalse(owner.onBackPressedDispatcher.hasEnabledCallbacks())
    }

    @Test
    fun backWithNothingToClose_leavesTheGlassesWindowOpen() {
        val window = composeRule.runOnUiThread { cockpitWindow().apply { show() } }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { window.press(KeyEvent.KEYCODE_BACK) }
        composeRule.waitForIdle()
        assertTrue(window.isShowing)
    }

    @Test
    fun windowAndOwnersStayAttachedAcrossSignInChanges() {
        val session = MutableStateFlow(AuthSessionState(isAuthenticated = false))
        val signedOutMessage = composeRule.activity.getString(R.string.urxr_signed_out)
        val window = composeRule.runOnUiThread { cockpitWindow(session).apply { show() } }
        composeRule.waitForIdle()
        val decor = window.window!!.decorView
        val lifecycleOwner = decor.findViewTreeLifecycleOwner()
        val vmStoreOwner = decor.findViewTreeViewModelStoreOwner()
        val savedStateOwner = decor.findViewTreeSavedStateRegistryOwner()
        val backOwner = decor.findViewTreeOnBackPressedDispatcherOwner()
        assertNotNull(lifecycleOwner)
        assertNotNull(vmStoreOwner)
        assertNotNull(savedStateOwner)
        assertNotNull(backOwner)
        composeRule.onNodeWithText(signedOutMessage).assertExists()

        session.value = AuthSessionState(isAuthenticated = true)
        composeRule.waitForIdle()
        assertTrue(window.isShowing)
        assertSame(lifecycleOwner, decor.findViewTreeLifecycleOwner())
        assertSame(vmStoreOwner, decor.findViewTreeViewModelStoreOwner())
        assertSame(savedStateOwner, decor.findViewTreeSavedStateRegistryOwner())
        assertSame(backOwner, decor.findViewTreeOnBackPressedDispatcherOwner())
        composeRule.onNodeWithContentDescription("Alerts", substring = true).assertExists()
        composeRule.onNodeWithText(signedOutMessage).assertDoesNotExist()

        session.value = AuthSessionState(isAuthenticated = false)
        composeRule.waitForIdle()
        assertTrue(window.isShowing)
        assertSame(lifecycleOwner, decor.findViewTreeLifecycleOwner())
        assertSame(vmStoreOwner, decor.findViewTreeViewModelStoreOwner())
        assertSame(savedStateOwner, decor.findViewTreeSavedStateRegistryOwner())
        assertSame(backOwner, decor.findViewTreeOnBackPressedDispatcherOwner())
        composeRule.onNodeWithContentDescription("Alerts", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(signedOutMessage).assertExists()
    }

    @Test
    fun dock_opensTheAlertsAndTheSession() {
        composeRule.runOnUiThread { cockpitWindow(AuthSessionState(isAuthenticated = true)).show() }
        composeRule.onNodeWithContentDescription("Alerts", substring = true).performClick()
        composeRule.onNode(isSelectable() and isSelected() and hasText("Alerts")).assertExists()

        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithContentDescription("Close menu").assertDoesNotExist()
        composeRule.onNode(isSelectable() and isSelected() and hasText("Alerts")).assertDoesNotExist()
    }

    @Test
    fun alertsFromTheDock_closeTheLogsThatCoverThem() {
        composeRule.runOnUiThread { cockpitWindow(AuthSessionState(isAuthenticated = true)).show() }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { workspace.viewContainerLogs(DockerContainer(id = "c1", name = "loki")) }
        composeRule.waitForIdle()
        composeRule.onNode(isSelectable() and hasText("Alerts")).assertDoesNotExist()

        composeRule.onNodeWithContentDescription("Alerts", substring = true).performClick()
        composeRule.onNode(isSelectable() and isSelected() and hasText("Alerts")).assertExists()
    }

    @Test
    fun withoutHouse_theDockHasNoItemForIt() {
        composeRule.runOnUiThread { cockpitWindow(AuthSessionState(isAuthenticated = true)).show() }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("House", substring = true).assertDoesNotExist()
    }

    @Test
    fun house_takesTheColumnFromWorkspace_andTheBellTakesItBack() {
        composeRule.runOnUiThread {
            cockpitWindow(AuthSessionState(isAuthenticated = true), houseEnabled = true).show()
        }
        composeRule.onNodeWithContentDescription("House, hidden").performClick()
        composeRule.onNodeWithText("House is not connected yet").assertExists()
        composeRule.onNodeWithContentDescription("Workspace, hidden").assertExists()

        composeRule.onNodeWithContentDescription("Alerts", substring = true).performClick()
        composeRule.onNodeWithText("House is not connected yet").assertDoesNotExist()
        composeRule.onNode(isSelectable() and isSelected() and hasText("Alerts")).assertExists()
    }

    @Test
    fun settings_giveTheColumnBackToHouse_andPressingItAgainHidesIt() {
        composeRule.runOnUiThread {
            cockpitWindow(AuthSessionState(isAuthenticated = true), houseEnabled = true).show()
        }
        composeRule.onNodeWithContentDescription("House, hidden").performClick()
        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithText("House is not connected yet").assertDoesNotExist()
        // The settings are in its column: the first press brings House back.
        composeRule.onNodeWithContentDescription("House, hidden").performClick()
        composeRule.onNodeWithText("House is not connected yet").assertExists()
        composeRule.onNodeWithContentDescription("House, shown").performClick()
        composeRule.onNodeWithText("House is not connected yet").assertDoesNotExist()
    }

    @Test
    fun unsavedSettingsOnGlasses_asksOnBackDockItemsAndSignOut() {
        val window = composeRule.runOnUiThread {
            cockpitWindow(
                session = AuthSessionState(isAuthenticated = true),
                houseEnabled = true,
                mediaHost = stubMediaHost(),
            ).apply { show() }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNode(isSelectable() and hasText("Servers")).performClick()
        composeRule.onNodeWithContentDescription("Termix").performTextReplacement("https://typed.example.com")
        composeRule.waitForIdle()

        // Glasses Back: 1st Back asks before leaving; 2nd Back dismisses the question and keeps Settings open.
        composeRule.runOnUiThread { window.press(KeyEvent.KEYCODE_BACK) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        composeRule.runOnUiThread { window.press(KeyEvent.KEYCODE_BACK) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Leave without saving?").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Close settings").assertExists()

        // Dock items: Workspace, House, Media, Alerts all ask first.
        for (wayOut in listOf(
            { composeRule.onNodeWithContentDescription("Workspace, hidden").performClick() },
            { composeRule.onNodeWithContentDescription("House, hidden").performClick() },
            { composeRule.onNodeWithContentDescription("Media, hidden").performClick() },
            { composeRule.onNodeWithContentDescription("Alerts", substring = true).performClick() },
        )) {
            wayOut()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Leave without saving?").assertExists()
            composeRule.onNodeWithText("Keep editing").performClick()
            composeRule.waitForIdle()
        }

        // Menu Sign out asks before signing out.
        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.onNodeWithText("Sign out").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sign out of Helix?").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        // Leaving via dock House clears settings and shows House.
        composeRule.onNodeWithContentDescription("House, hidden").performClick()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("House is not connected yet").assertExists()
    }

    private fun Dialog.press(keyCode: Int) {
        dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    /** Signed out it shows one line of text. */
    private fun cockpitWindow(
        session: AuthSessionState = AuthSessionState(),
        houseEnabled: Boolean = false,
        mediaHost: EmbeddedMediaHost? = null,
    ): UrxrCockpitPresentation = cockpitWindow(MutableStateFlow(session), houseEnabled, mediaHost)

    private fun cockpitWindow(
        authSession: MutableStateFlow<AuthSessionState>,
        houseEnabled: Boolean = false,
        mediaHost: EmbeddedMediaHost? = null,
    ): UrxrCockpitPresentation {
        val activity = composeRule.activity
        val displays = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val repo = FakeWorkspaceTreeRepository()
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val buffers = TerminalBufferRegistry(activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        workspace = WorkspaceViewModel(repo)
        return UrxrCockpitPresentation(
            outerContext = activity,
            display = displays.getDisplay(ShadowDisplayManager.addDisplay("w1920dp-h1080dp")),
            authSession = authSession,
            streamViewModel = stream,
            streamUiState = stream.uiState,
            terminalViewModel = terminal,
            terminalUiState = terminal.uiState,
            workspaceViewModel = workspace,
            workspaceUiState = workspace.uiState,
            dashboardViewModel = DashboardViewModel(
                authManager = FakeAuthManager(),
                repository = FakeHomelabRepository().apply {
                    _hosts.value = listOf(TermixHost(id = 1L, name = "core", ip = "192.0.2.10"))
                },
                displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
            ),
            mediaChooserHost = mediaHost,
            houseEnabled = houseEnabled,
        )
    }

    private fun stubMediaHost() = object : EmbeddedMediaHost {
        override val id: String = "media"
        override val providesOwnVideoSurface: Boolean = true

        @Composable
        override fun isAvailable(): Boolean = true

        @Composable
        override fun hasVideo(): Boolean = false

        @Composable
        override fun Content(state: EmbeddedMediaState, modifier: Modifier) = Text("Media", modifier)
    }

    private fun showWindow(content: @Composable () -> Unit): UrxrPresentationOwner {
        val owner = UrxrPresentationOwner()
        val window = Dialog(composeRule.activity)
        window.window?.decorView?.apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeOnBackPressedDispatcherOwner(owner)
        }
        window.setContentView(
            ComposeView(composeRule.activity).apply {
                setContent { CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner) { content() } }
            },
        )
        window.show()
        owner.resume()
        return owner
    }
}
