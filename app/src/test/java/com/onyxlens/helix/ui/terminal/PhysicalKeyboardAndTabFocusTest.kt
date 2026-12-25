package com.onyxlens.helix.ui.terminal

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.auth.BiometricLockState
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.panels.CockpitArea
import com.onyxlens.helix.ui.panels.HelixPanelsHost
import com.onyxlens.helix.ui.spatial.UrxrCockpitPresentation
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixFormFactor
import com.onyxlens.helix.ui.theme.HelixTheme
import com.onyxlens.helix.ui.theme.LocalHelixFormFactor
import com.onyxlens.helix.ui.tree.HelixTreeApp
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager

/**
 * Physical keyboard keys (Ctrl, Alt, Tab, Esc, arrows, Home, End, PgUp, PgDn) and tab-pick focus across
 * Panels, Tree, a separate window, and the glasses.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-mdpi")
class PhysicalKeyboardAndTabFocusTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val core = TermixHost(id = 1L, name = "core", ip = "192.0.2.10")
    private val nas = TermixHost(id = 2L, name = "nas", ip = "192.0.2.20")

    private val physicalKeySequences = listOf(
        "\u0003", // Ctrl+C
        "\u001Bx", // Alt+X
        "\t", // Tab
        "\u001B", // Esc
        "\u001B[A", // Up
        "\u001B[B", // Down
        "\u001B[D", // Left
        "\u001B[C", // Right
        "\u001B[H", // Home
        "\u001B[F", // End
        "\u001B[5~", // PgUp
        "\u001B[6~", // PgDn
    )

    private fun sendAllPhysicalKeys() {
        composeRule.onNode(isFocused()).performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.C) }
            withKeyDown(Key.AltLeft) { pressKey(Key.X) }
            pressKey(Key.Tab)
            pressKey(Key.Escape)
            pressKey(Key.DirectionUp)
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionLeft)
            pressKey(Key.DirectionRight)
            pressKey(Key.MoveHome)
            pressKey(Key.MoveEnd)
            pressKey(Key.PageUp)
            pressKey(Key.PageDown)
        }
        composeRule.waitForIdle()
    }

    private fun terminalTab(name: String) = composeRule.onNode(
        SemanticsMatcher("terminal tab $name") { node ->
            node.config.getOrNull(SemanticsProperties.Role) == Role.Tab &&
                node.config.getOrNull(SemanticsProperties.Text)?.map { it.text } == listOf(name)
        },
    )

    /** Taps the label side of a tab (left of any trailing Close button) with a real pointer tap. */
    private fun SemanticsNodeInteraction.tapTab() {
        performTouchInput { click(Offset(width * 0.25f, height * 0.5f)) }
        composeRule.waitForIdle()
    }

    private fun typeLettersLs() {
        composeRule.onNode(isFocused()).performKeyInput {
            pressKey(Key.L)
            pressKey(Key.S)
        }
        composeRule.waitForIdle()
    }

    private fun makeHostDeps(
        transport: PlayedTransport,
        xrPresent: Boolean = true,
    ): HostDeps {
        val auth = FakeAuthManager().apply {
            _sessionState.value = AuthSessionState(isAuthenticated = true, username = "demo")
        }
        val homelab = FakeHomelabRepository().apply { _hosts.value = listOf(core, nas) }
        val repo = FakeWorkspaceTreeRepository()
        val displays = DisplayBackendDetector(FakeSpatialProbe(xrPresent = xrPresent))
        val dashboard = DashboardViewModel(auth, homelab, displays)
        val terminal = TerminalViewModel(transport, repo, TerminalBufferRegistry(composeRule.activity.lifecycleScope))
        val workspace = WorkspaceViewModel(repo)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val spatial = SpatialViewModel(displays)
        val tree = TreeViewModel(repo)
        return HostDeps(dashboard, terminal, workspace, stream, spatial, tree)
    }

    private fun openConnectedPair(transport: PlayedTransport, terminal: TerminalViewModel): Pair<String, String> {
        var first = ""
        var second = ""
        composeRule.runOnIdle {
            first = terminal.openHostSshTab(core)
            second = terminal.openHostSshTab(nas)
        }
        composeRule.waitForIdle()
        transport.says(first, TerminalConnectionState.Connected)
        transport.says(second, TerminalConnectionState.Connected)
        composeRule.waitForIdle()
        return first to second
    }

    @Test
    fun panels_physicalKeysAndTabPickFocusWork() {
        val transport = PlayedTransport()
        val deps = makeHostDeps(transport, xrPresent = true)
        composeRule.setContent {
            CompositionLocalProvider(LocalHelixFormFactor provides HelixFormFactor.Xr) {
                HelixTheme {
                    Box(Modifier.requiredSize(1280.dp, 800.dp)) {
                        HelixPanelsHost(
                            dashboardViewModel = deps.dashboard,
                            terminalViewModel = deps.terminal,
                            workspaceViewModel = deps.workspace,
                            streamViewModel = deps.stream,
                            spatialViewModel = deps.spatial,
                            initialArea = CockpitArea.TERMINAL,
                            onDetachWindow = {},
                            onRequestFullSpace = {},
                            onRequestHomeSpace = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        val (first, second) = openConnectedPair(transport, deps.terminal)

        // Put focus on the Stream tab in the header, then tap a terminal tab: typing must go to that shell.
        composeRule.onNodeWithText("Stream").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        terminalTab("core").tapTab()
        transport.sent.clear()
        typeLettersLs()
        assertEquals(listOf(first to "l", first to "s"), transport.sent.toList())

        transport.sent.clear()
        sendAllPhysicalKeys()
        assertEquals(physicalKeySequences.map { first to it }, transport.sent.toList())

        // Pick second tab and confirm typing goes to it, not to the header Stream button.
        terminalTab("nas").tapTab()
        transport.sent.clear()
        typeLettersLs()
        assertEquals(listOf(second to "l", second to "s"), transport.sent.toList())
    }

    @Test
    fun tree_physicalKeysAndTabPickFocusWork() {
        val transport = PlayedTransport()
        val deps = makeHostDeps(transport, xrPresent = true)
        composeRule.setContent {
            CompositionLocalProvider(LocalHelixFormFactor provides HelixFormFactor.Xr) {
                HelixTheme {
                    Box(Modifier.requiredSize(1280.dp, 800.dp)) {
                        HelixTreeApp(
                            dashboardViewModel = deps.dashboard,
                            terminalViewModel = deps.terminal,
                            streamViewModel = deps.stream,
                            spatialViewModel = deps.spatial,
                            treeViewModel = deps.tree,
                            onDetachWindow = {},
                            onRequestFullSpace = {},
                            onRequestHomeSpace = {},
                            monitoringViewModel = null,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        val (first, second) = openConnectedPair(transport, deps.terminal)

        composeRule.onNodeWithText("Terminal · core").tapTab()
        transport.sent.clear()
        typeLettersLs()
        assertEquals(listOf(first to "l", first to "s"), transport.sent.toList())

        transport.sent.clear()
        sendAllPhysicalKeys()
        assertEquals(physicalKeySequences.map { first to it }, transport.sent.toList())

        composeRule.onNodeWithText("Terminal · nas").tapTab()
        transport.sent.clear()
        typeLettersLs()
        assertEquals(listOf(second to "l", second to "s"), transport.sent.toList())
    }

    @Test
    fun detachedWindow_physicalKeysAndTabPickFocusWork() {
        val transport = PlayedTransport()
        val deps = makeHostDeps(transport, xrPresent = true)
        composeRule.setContent {
            CompositionLocalProvider(LocalHelixFormFactor provides HelixFormFactor.Xr) {
                HelixTheme {
                    TerminalScreen(viewModel = deps.terminal, showTabBar = true)
                }
            }
        }
        val (first, second) = openConnectedPair(transport, deps.terminal)

        composeRule.onNodeWithText("core").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        transport.sent.clear()
        typeLettersLs()
        assertEquals(listOf(first to "l", first to "s"), transport.sent.toList())

        transport.sent.clear()
        sendAllPhysicalKeys()
        assertEquals(physicalKeySequences.map { first to it }, transport.sent.toList())

        composeRule.onNodeWithText("nas").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        transport.sent.clear()
        typeLettersLs()
        assertEquals(listOf(second to "l", second to "s"), transport.sent.toList())
    }

    @Test
    fun glasses_physicalKeysAndTabPickFocusWork() {
        val transport = PlayedTransport()
        val deps = makeHostDeps(transport, xrPresent = false)
        val activity = composeRule.activity
        val displays = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val presentation = composeRule.runOnUiThread {
            UrxrCockpitPresentation(
                outerContext = activity,
                display = displays.getDisplay(ShadowDisplayManager.addDisplay("w1920dp-h1080dp")),
                authSession = MutableStateFlow(AuthSessionState(isAuthenticated = true, username = "demo")),
                lockState = MutableStateFlow(BiometricLockState()),
                streamViewModel = deps.stream,
                streamUiState = deps.stream.uiState,
                terminalViewModel = deps.terminal,
                terminalUiState = deps.terminal.uiState,
                workspaceViewModel = deps.workspace,
                workspaceUiState = deps.workspace.uiState,
                dashboardViewModel = deps.dashboard,
            ).apply { show() }
        }
        try {
            val (first, second) = openConnectedPair(transport, deps.terminal)

            terminalTab("core").performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            transport.sent.clear()
            dispatchAllPhysicalKeyEvents(presentation)
            assertEquals(physicalKeySequences.map { first to it }, transport.sent.toList())

            terminalTab("nas").performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            transport.sent.clear()
            composeRule.runOnUiThread {
                presentation.pressKey(AndroidKeyEvent.KEYCODE_L)
                presentation.pressKey(AndroidKeyEvent.KEYCODE_S)
            }
            composeRule.waitForIdle()
            assertEquals(listOf(second to "l", second to "s"), transport.sent.toList())
        } finally {
            composeRule.runOnUiThread { presentation.dismiss() }
        }
    }

    private fun dispatchAllPhysicalKeyEvents(presentation: UrxrCockpitPresentation) {
        val keys = listOf(
            AndroidKeyEvent.KEYCODE_C to AndroidKeyEvent.META_CTRL_ON,
            AndroidKeyEvent.KEYCODE_X to AndroidKeyEvent.META_ALT_ON,
            AndroidKeyEvent.KEYCODE_TAB to 0,
            AndroidKeyEvent.KEYCODE_ESCAPE to 0,
            AndroidKeyEvent.KEYCODE_DPAD_UP to 0,
            AndroidKeyEvent.KEYCODE_DPAD_DOWN to 0,
            AndroidKeyEvent.KEYCODE_DPAD_LEFT to 0,
            AndroidKeyEvent.KEYCODE_DPAD_RIGHT to 0,
            AndroidKeyEvent.KEYCODE_MOVE_HOME to 0,
            AndroidKeyEvent.KEYCODE_MOVE_END to 0,
            AndroidKeyEvent.KEYCODE_PAGE_UP to 0,
            AndroidKeyEvent.KEYCODE_PAGE_DOWN to 0,
        )
        composeRule.runOnUiThread {
            keys.forEach { (code, meta) -> presentation.pressKey(code, meta) }
        }
        composeRule.waitForIdle()
    }

    private fun UrxrCockpitPresentation.pressKey(keyCode: Int, metaState: Int = 0) {
        dispatchKeyEvent(AndroidKeyEvent(0L, 0L, AndroidKeyEvent.ACTION_DOWN, keyCode, 0, metaState))
        dispatchKeyEvent(AndroidKeyEvent(0L, 0L, AndroidKeyEvent.ACTION_UP, keyCode, 0, metaState))
    }

    private data class HostDeps(
        val dashboard: DashboardViewModel,
        val terminal: TerminalViewModel,
        val workspace: WorkspaceViewModel,
        val stream: StreamViewModel,
        val spatial: SpatialViewModel,
        val tree: TreeViewModel,
    )
}
