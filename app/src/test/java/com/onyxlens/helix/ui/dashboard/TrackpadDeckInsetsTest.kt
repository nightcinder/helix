package com.onyxlens.helix.ui.dashboard

import android.content.Context
import android.hardware.display.DisplayManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.activity.ComponentActivity
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.R
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.spatial.ExternalDisplayDescriptor
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.spatial.LocalUrxrScreenshot
import com.onyxlens.helix.ui.spatial.UrxrCockpitPresentation
import com.onyxlens.helix.ui.spatial.UrxrScreenshotController
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager

/** The status bar takes every tap inside its height, so the trackpad's two buttons must sit below it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrackpadDeckInsetsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun screenshotAndExit_startBelowTheStatusBar_atDrawnPositions() {
        val probe = FakeSpatialProbe(externalDisplays = listOf(ExternalDisplayDescriptor(2, "URXR ONE")))
        val detector = DisplayBackendDetector(probe)
        val workspaceRepo = FakeWorkspaceTreeRepository()
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) },
            repository = FakeHomelabRepository(),
            displayBackendDetector = detector,
        )
        val spatial = SpatialViewModel(detector).apply { detectDisplayBackend() }
        val terminal = TerminalViewModel(
            FakeTerminalTransport(),
            workspaceRepo,
            TerminalBufferRegistry(composeRule.activity.lifecycleScope),
        )
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val workspace = WorkspaceViewModel(workspaceRepo)
        val screenshot = UrxrScreenshotController(composeRule.activity, composeRule.activity.lifecycleScope)
        composeRule.runOnUiThread {
            screenshot.presentation = signedOutPresentation(dashboard, stream, terminal, workspace).apply { show() }
        }

        val insets = WindowInsetsCompat.Builder()
            .setInsets(
                WindowInsetsCompat.Type.statusBars(),
                Insets.of(0, with(composeRule.density) { STATUS_BAR.roundToPx() }, 0, 0),
            )
            .build()
        composeRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
                HelixTheme {
                    CompositionLocalProvider(LocalUrxrScreenshot provides screenshot) {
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
        }
        composeRule.waitForIdle()

        val screenshotLabel = composeRule.activity.getString(R.string.urxr_capture_action)
        val shot = composeRule.onNode(hasText(screenshotLabel) and hasClickAction()).getUnclippedBoundsInRoot()
        val exit = composeRule.onNode(hasText("Exit") and hasClickAction()).getUnclippedBoundsInRoot()
        listOf(shot, exit).forEach { bounds ->
            assertEquals((STATUS_BAR + BUTTON_MARGIN).value, bounds.top.value, 1f)
            assertEquals(56f, (bounds.bottom - bounds.top).value, 1f)
        }
        assertEquals(ButtonSideMargin.value, shot.left.value, 1f)
        val screenWidth = composeRule.activity.resources.configuration.screenWidthDp.dp
        assertEquals(ButtonSideMargin.value, (screenWidth - exit.right).value, 1f)
    }

    /** Signed out, so the glasses window shows one line of text; it only has to exist for Screenshot to appear. */
    private fun signedOutPresentation(
        dashboard: DashboardViewModel,
        stream: StreamViewModel,
        terminal: TerminalViewModel,
        workspace: WorkspaceViewModel,
    ): UrxrCockpitPresentation {
        val displays = composeRule.activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        return UrxrCockpitPresentation(
            outerContext = composeRule.activity,
            display = displays.getDisplay(ShadowDisplayManager.addDisplay("w1920dp-h1080dp")),
            authSession = MutableStateFlow(AuthSessionState()),
            streamViewModel = stream,
            streamUiState = stream.uiState,
            terminalViewModel = terminal,
            terminalUiState = terminal.uiState,
            workspaceViewModel = workspace,
            workspaceUiState = workspace.uiState,
            dashboardViewModel = dashboard,
        )
    }

    private companion object {
        val STATUS_BAR = 48.dp
        val BUTTON_MARGIN = 8.dp
        val ButtonSideMargin = 12.dp
    }
}
