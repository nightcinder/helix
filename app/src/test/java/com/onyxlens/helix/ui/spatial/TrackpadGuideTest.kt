package com.onyxlens.helix.ui.spatial

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.lifecycle.lifecycleScope
import com.onyxlens.helix.core.model.StreamInputEvent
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
import com.onyxlens.helix.ui.panels.CockpitArea
import com.onyxlens.helix.ui.panels.HelixPanelsHost
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SpatialViewModel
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

/** The redrawn glasses trackpad guide: content, controller close rules, and both menu routes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp-mdpi")
class TrackpadGuideTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val expectedRows = listOf(
        "One finger" to "Move the cursor",
        "Tap" to "Click",
        "Two fingers" to "Scroll",
        "Two-finger tap" to "Right-click",
        "Left edge" to "Back",
        "Right edge" to "Dock",
        "Bottom edge" to "Keyboard",
        "Hold volume down" to "Recenter",
    )

    @Test
    fun guideRows_matchTheDrawnEightPairs() {
        assertEquals(expectedRows, trackpadGuideRows)
    }

    @Test
    fun guideScale_isFullSizeWhenThereIsRoom_andShrinksToFitAShortDisplay() {
        assertEquals(1f, trackpadGuideScale(960f, 1080f), 0.001f)
        assertEquals(540f / 680f, trackpadGuideScale(960f, 540f), 0.001f)
        assertEquals(0.5f, trackpadGuideScale(330f, 1000f), 0.001f)
        assertEquals(1f, trackpadGuideScale(0f, 540f), 0.001f)
    }

    @Test
    fun guideOverlay_drawsTheTitleAndEightRowsOnTheGlasses() {
        val cursor = UrxrCursorController()
        cursor.setCheatSheetVisible(true)
        showCockpit(cursor)
        composeRule.onNodeWithText("Trackpad").assertExists()
        expectedRows.forEach { (gesture, effect) ->
            composeRule.onNodeWithText(gesture).assertExists()
            composeRule.onNodeWithText(effect).assertExists()
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w960dp-h540dp-mdpi")
    fun guideOverlay_fitsAllEightRowsOnAShortDisplay() {
        val cursor = UrxrCursorController()
        cursor.setCheatSheetVisible(true)
        showCockpit(cursor)
        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        expectedRows.forEach { (_, effect) ->
            val bounds = composeRule.onNodeWithText(effect).assertIsDisplayed().getUnclippedBoundsInRoot()
            val detail = "$effect top=${bounds.top} bottom=${bounds.bottom} root=$root"
            assertTrue(detail, bounds.top.value >= root.top.value - 1f)
            assertTrue(detail, bounds.bottom.value <= root.bottom.value + 1f)
        }
    }

    @Test
    fun moveWhileGuideIsOpen_closesItAndMovesTheCursor() {
        val controller = UrxrCursorController(initialViewportWidthPx = 1920f, initialViewportHeightPx = 1080f)
        controller.setCheatSheetVisible(true)
        controller.moveBy(20f, 10f)
        assertFalse(controller.state.value.cheatSheetVisible)
        assertEquals(980f, controller.state.value.xPx, 0.01f)
        assertEquals(550f, controller.state.value.yPx, 0.01f)
    }

    @Test
    fun glassesMenu_alwaysShowsTrackpadGuide_andChoosingItOpensTheGuide() {
        val cursor = UrxrCursorController()
        showCockpit(cursor)
        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.onNodeWithText("Settings").assertExists()
        composeRule.onNodeWithText("Refresh homelab").assertExists()
        composeRule.onNodeWithText("Trackpad guide").assertExists()
        composeRule.onNodeWithText("Sign out").assertExists()
        composeRule.onNodeWithText("Trackpad deck").assertDoesNotExist()
        composeRule.onNodeWithText("Trackpad guide").performClick()
        composeRule.waitForIdle()
        assertTrue(cursor.state.value.cheatSheetVisible)
        composeRule.onNodeWithText("Trackpad").assertExists()
        composeRule.onNodeWithText("Move the cursor").assertExists()
        composeRule.onNodeWithText("Refresh homelab").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h900dp")
    fun panelsMenu_showsTrackpadGuideOnlyWithGlasses_andChoosingItOpensTheGuide() {
        val cursor = UrxrCursorController()
        var trackpadOpened = 0
        showPanels(cursor, glassesAttached = true, onOpenTrackpad = { trackpadOpened++ })
        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.onNodeWithText("Trackpad deck").assertExists()
        composeRule.onNodeWithText("Trackpad guide").assertExists()
        composeRule.onNodeWithText("Trackpad guide").performClick()
        composeRule.waitForIdle()
        assertTrue(cursor.state.value.cheatSheetVisible)
        assertEquals(0, trackpadOpened)
        composeRule.onNodeWithText("Trackpad deck").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h900dp")
    fun panelsMenu_withoutGlasses_hasNoTrackpadRows() {
        showPanels(UrxrCursorController(), glassesAttached = false, onOpenTrackpad = null)
        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.onNodeWithText("Settings").assertExists()
        composeRule.onNodeWithText("Trackpad deck").assertDoesNotExist()
        composeRule.onNodeWithText("Trackpad guide").assertDoesNotExist()
        composeRule.onNodeWithText("Sign out").assertExists()
    }

    @Test
    fun restOpensTheGuideOnTheController_andReleaseHidesIt() {
        val controller = UrxrCursorController()
        val machine = TrackpadGestureMachine(
            viewportWidthPx = 412f,
            viewportHeightPx = 915f,
            edgeBandPx = 56f,
            bottomBandPx = 72f,
            bandsTopPx = 128f,
            tapSlopPx = 8f,
        )
        val onAction: (TrackpadAction) -> Unit = { action ->
            if (action is TrackpadAction.SetCheatSheet) controller.setCheatSheetVisible(action.visible)
        }
        machine.onFirstDown(206f, 400f, uptimeMs = 0L)
        assertEquals(1000L, machine.remainingRestMs(0L))
        machine.triggerRestCheatSheet(onAction)
        assertTrue(controller.state.value.cheatSheetVisible)
        machine.onAllReleased(uptimeMs = 1200L, onAction = onAction)
        assertFalse(controller.state.value.cheatSheetVisible)
    }

    @Test
    fun clickWhileGuideIsOpen_closesItWithoutClickingBehind() {
        val streamEvents = mutableListOf<StreamInputEvent>()
        val motions = mutableListOf<UrxrSyntheticMotion>()
        val controller = UrxrCursorController(
            initialViewportWidthPx = 1920f,
            initialViewportHeightPx = 1080f,
            onStreamInput = streamEvents::add,
        )
        controller.attachMotionSink(motions::add)
        controller.setMoonlightPanel(UrxrRect(0f, 0f, 1920f, 1080f), streamActive = true)
        controller.setCheatSheetVisible(true)
        motions.clear()
        streamEvents.clear()

        controller.click()

        assertFalse(controller.state.value.cheatSheetVisible)
        assertTrue(
            motions.none {
                it.kind == UrxrSyntheticMotionKind.DOWN ||
                    it.kind == UrxrSyntheticMotionKind.UP ||
                    it.kind == UrxrSyntheticMotionKind.RIGHT_CLICK ||
                    it.kind == UrxrSyntheticMotionKind.SCROLL
            },
        )
        assertTrue(streamEvents.none { it is StreamInputEvent.MouseButton || it is StreamInputEvent.HighResScroll })
    }

    @Test
    fun backWhileGuideIsOpen_closesItWithoutGoingBackBehind() {
        val keyCodes = mutableListOf<Int>()
        var navigated = 0
        val controller = UrxrCursorController(
            initialViewportWidthPx = 1920f,
            initialViewportHeightPx = 1080f,
            onNavigateBack = {
                navigated++
                true
            },
        )
        controller.attachKeySink { code, _ ->
            keyCodes.add(code)
            true
        }
        controller.setCheatSheetVisible(true)

        controller.performBack()

        assertFalse(controller.state.value.cheatSheetVisible)
        assertTrue(keyCodes.isEmpty())
        assertEquals(0, navigated)

        controller.performBack()
        assertEquals(1, navigated)
        assertTrue(keyCodes.isEmpty())
    }

    private fun showCockpit(cursor: UrxrCursorController) {
        val repo = FakeWorkspaceTreeRepository()
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val workspace = WorkspaceViewModel(repo)
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository(),
            displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
        )
        composeRule.setContent {
            HelixTheme {
                UrxrExternalCockpit(
                    streamViewModel = stream,
                    terminalViewModel = terminal,
                    workspaceViewModel = workspace,
                    dashboardViewModel = dashboard,
                    cursorController = cursor,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun showPanels(
        cursor: UrxrCursorController,
        glassesAttached: Boolean,
        onOpenTrackpad: (() -> Unit)?,
    ) {
        val repo = FakeWorkspaceTreeRepository()
        val displays = DisplayBackendDetector(
            FakeSpatialProbe(
                externalDisplays = if (glassesAttached) {
                    listOf(ExternalDisplayDescriptor(2, "URXR ONE"))
                } else {
                    emptyList()
                },
            ),
        )
        val buffers = TerminalBufferRegistry(composeRule.activity.lifecycleScope)
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager(),
            repository = FakeHomelabRepository(),
            displayBackendDetector = displays,
        )
        val terminal = TerminalViewModel(FakeTerminalTransport(), repo, buffers)
        val workspace = WorkspaceViewModel(repo)
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val spatial = SpatialViewModel(displays).apply { detectDisplayBackend() }
        composeRule.setContent {
            HelixTheme {
                CompositionLocalProvider(LocalUrxrCursorController provides cursor) {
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
                        onOpenTrackpad = onOpenTrackpad,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }
}
