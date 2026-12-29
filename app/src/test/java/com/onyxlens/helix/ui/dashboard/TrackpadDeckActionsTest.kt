package com.onyxlens.helix.ui.dashboard

import android.content.Context
import android.hardware.display.DisplayManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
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
import com.onyxlens.helix.ui.spatial.LocalUrxrCursorController
import com.onyxlens.helix.ui.spatial.LocalUrxrScreenshot
import com.onyxlens.helix.ui.spatial.UrxrCursorController
import com.onyxlens.helix.ui.spatial.UrxrCursorState
import com.onyxlens.helix.ui.spatial.UrxrCockpitPresentation
import com.onyxlens.helix.ui.spatial.UrxrRect
import com.onyxlens.helix.ui.spatial.UrxrScreenshotController
import com.onyxlens.helix.ui.spatial.UrxrSyntheticMotion
import com.onyxlens.helix.ui.spatial.trackpadDeckSessionKey
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager

/** Deck buttons stay off the glasses cursor, Exit sticks for the session, and Screenshot keeps its states. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrackpadDeckActionsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private class CursorProbe {
        val motions = mutableListOf<UrxrSyntheticMotion>()
        val streamEvents = mutableListOf<com.onyxlens.helix.core.model.StreamInputEvent>()
        val keyCodes = mutableListOf<Int>()
        val controller = UrxrCursorController(
            initialViewportWidthPx = 1920f,
            initialViewportHeightPx = 1080f,
            onStreamInput = streamEvents::add,
        ).also { cursor ->
            cursor.attachMotionSink(motions::add)
            cursor.attachKeySink { code, _ ->
                keyCodes.add(code)
                true
            }
            cursor.setDockBounds(UrxrRect(700f, 16f, 1220f, 72f))
            cursor.setMoonlightPanel(UrxrRect(0f, 0f, 1920f, 1080f), streamActive = true)
        }

        fun reset() {
            motions.clear()
            streamEvents.clear()
            keyCodes.clear()
        }

        fun snapshot(): UrxrCursorState = controller.state.value
    }

    private inner class Fixture {
        val repo = FakeWorkspaceTreeRepository()
        val streamClient = FakeMoonlightStreamClient()
        val probes = FakeSpatialProbe(externalDisplays = listOf(ExternalDisplayDescriptor(2, "URXR ONE")))
        val displays = DisplayBackendDetector(probes)
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) },
            repository = FakeHomelabRepository(),
            displayBackendDetector = displays,
        )
        val spatial = SpatialViewModel(displays).apply { detectDisplayBackend() }
        val terminal = TerminalViewModel(
            FakeTerminalTransport(),
            repo,
            TerminalBufferRegistry(composeRule.activity.lifecycleScope),
        )
        val stream = StreamViewModel(streamClient, FakeClipboardBridge())
        val workspace = WorkspaceViewModel(repo)
    }

    @Test
    fun deck_showsBandLabelsAndNoCentreText() {
        val fixture = Fixture()
        showDeck(fixture)
        composeRule.onNodeWithText("Screenshot").assertDoesNotExist()
        composeRule.onNodeWithText("Exit").assertExists()
        composeRule.onNodeWithText("Back").assertExists()
        composeRule.onNodeWithText("Dock").assertExists()
        composeRule.onNodeWithText("Keyboard").assertExists()
        composeRule.onNodeWithText("Eyes-free trackpad").assertDoesNotExist()
        composeRule.onNodeWithText("Rest one finger for 1 s to view gestures on glasses").assertDoesNotExist()
    }

    @Test
    fun buttonTaps_sendNothingToTheCursorController_andExitDismissesTheSession() {
        val fixture = Fixture()
        val probe = CursorProbe().apply { reset() }
        val screenshot = availableScreenshot(fixture)
        showDeck(fixture, probe, screenshot)
        val before = probe.snapshot()
        val expectedKey = trackpadDeckSessionKey(fixture.spatial.uiState.value)

        composeRule.onNodeWithText("Screenshot").performClick()
        composeRule.waitForIdle()
        assertCursorUntouched(probe, before)
        assertNull(fixture.spatial.uiState.value.dismissedTrackpadKey)

        composeRule.onNodeWithText("Exit").performClick()
        composeRule.waitForIdle()
        assertCursorUntouched(probe, before)
        assertEquals(expectedKey, fixture.spatial.uiState.value.dismissedTrackpadKey)
        composeRule.onNodeWithText("Exit").assertDoesNotExist()
    }

    @Test
    fun exit_dismissalSticksThroughRecompositionAndStreamChange_andReturnsOnANewSession() {
        val fixture = Fixture()
        showDeck(fixture)
        val expectedKey = trackpadDeckSessionKey(fixture.spatial.uiState.value)

        composeRule.onNodeWithText("Exit").performClick()
        composeRule.waitForIdle()
        assertEquals(expectedKey, fixture.spatial.uiState.value.dismissedTrackpadKey)
        composeRule.onNodeWithText("Exit").assertDoesNotExist()

        // Recomposition and a stream state change keep the same session key, so the deck stays off.
        fixture.spatial.recenter3Dof()
        fixture.streamClient._state.value = StreamConnectionState(status = StreamConnectionStatus.Connecting)
        composeRule.waitForIdle()
        assertFalse(fixture.spatial.uiState.value.dismissedTrackpadKey.isNullOrEmpty())
        composeRule.onNodeWithText("Exit").assertDoesNotExist()

        // A new presentation bumps the session epoch and brings the deck back.
        fixture.spatial.setUrxrPresentationActive(true)
        composeRule.waitForIdle()
        assertNotEquals(expectedKey, trackpadDeckSessionKey(fixture.spatial.uiState.value))
        composeRule.onNodeWithText("Exit").assertExists()
    }

    @Test
    fun screenshotUnavailable_hidesScreenshotAndKeepsExit() {
        val fixture = Fixture()
        showDeck(fixture, screenshot = null)
        composeRule.onNodeWithText("Screenshot").assertDoesNotExist()
        composeRule.onNodeWithText("Exit").assertExists()
        composeRule.onNodeWithText("Exit").performClick()
        composeRule.waitForIdle()
        assertEquals(
            trackpadDeckSessionKey(fixture.spatial.uiState.value),
            fixture.spatial.uiState.value.dismissedTrackpadKey,
        )
    }

    @Test
    fun screenshotWithoutPresentation_hidesScreenshotAndKeepsExit() {
        val fixture = Fixture()
        val screenshot = UrxrScreenshotController(composeRule.activity, composeRule.activity.lifecycleScope)
        showDeck(fixture, screenshot = screenshot)
        composeRule.onNodeWithText("Screenshot").assertDoesNotExist()
        composeRule.onNodeWithText("Exit").assertExists()
    }

    @Test
    fun afterExit_panelsMenuKeepsTrackpadRows_andChoosingGuideOpensIt() {
        val fixture = Fixture()
        val probe = CursorProbe().apply { reset() }
        showDeck(fixture, probe, screenshot = null)
        composeRule.onNodeWithText("Exit").performClick()
        composeRule.waitForIdle()
        assertFalse(fixture.spatial.uiState.value.dismissedTrackpadKey.isNullOrEmpty())

        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.onNodeWithText("Trackpad deck").assertExists()
        composeRule.onNodeWithText("Trackpad guide").performClick()
        composeRule.waitForIdle()

        assertTrue(probe.controller.state.value.cheatSheetVisible)
        assertFalse(fixture.spatial.uiState.value.dismissedTrackpadKey.isNullOrEmpty())
        composeRule.onNodeWithText("Exit").assertDoesNotExist()
    }

    @Test
    fun screenshotPending_showsPendingStateAndIgnoresTaps() {
        val fixture = Fixture()
        val screenshot = availableScreenshot(fixture)
        screenshot.inProgress = true
        val probe = CursorProbe().apply { reset() }
        showDeck(fixture, probe, screenshot)
        val before = probe.snapshot()

        composeRule.onNodeWithText("Screenshot").assertIsNotEnabled()
        composeRule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        composeRule.onNodeWithText("Screenshot").performTouchInput { click() }
        composeRule.waitForIdle()

        assertCursorUntouched(probe, before)
        assertTrue(screenshot.inProgress)
        assertNull(fixture.spatial.uiState.value.dismissedTrackpadKey)
        composeRule.onNodeWithText("Exit").assertExists()
    }

    private fun assertCursorUntouched(probe: CursorProbe, before: UrxrCursorState) {
        assertEquals(before, probe.snapshot())
        assertTrue(probe.motions.isEmpty())
        assertTrue(probe.streamEvents.isEmpty())
        assertTrue(probe.keyCodes.isEmpty())
    }

    private fun showDeck(
        fixture: Fixture,
        cursor: CursorProbe? = null,
        screenshot: UrxrScreenshotController? = null,
    ) {
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(
                    LocalUrxrCursorController provides cursor?.controller,
                    LocalUrxrScreenshot provides screenshot,
                ) {
                    DashboardScreen(
                        viewModel = fixture.dashboard,
                        terminalViewModel = fixture.terminal,
                        workspaceViewModel = fixture.workspace,
                        streamViewModel = fixture.stream,
                        spatialViewModel = fixture.spatial,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun availableScreenshot(fixture: Fixture): UrxrScreenshotController {
        val screenshot = UrxrScreenshotController(composeRule.activity, composeRule.activity.lifecycleScope)
        composeRule.runOnUiThread {
            screenshot.presentation = signedOutPresentation(fixture).apply { show() }
        }
        return screenshot
    }

    private fun signedOutPresentation(fixture: Fixture): UrxrCockpitPresentation {
        val displays = composeRule.activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        return UrxrCockpitPresentation(
            outerContext = composeRule.activity,
            display = displays.getDisplay(ShadowDisplayManager.addDisplay("w1920dp-h1080dp")),
            authSession = MutableStateFlow(AuthSessionState()),
            streamViewModel = fixture.stream,
            streamUiState = fixture.stream.uiState,
            terminalViewModel = fixture.terminal,
            terminalUiState = fixture.terminal.uiState,
            workspaceViewModel = fixture.workspace,
            workspaceUiState = fixture.workspace.uiState,
            dashboardViewModel = fixture.dashboard,
        )
    }
}
