package com.onyxlens.helix.ui.spatial

import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.ui.state.SpecialTerminalKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrxrCursorControllerTest {

    @Test
    fun initialState_isCenteredAndLocalCursorVisible() {
        val controller = UrxrCursorController(initialViewportWidthPx = 3840f, initialViewportHeightPx = 1200f)

        val state = controller.state.value
        assertEquals(1920f, state.xPx, 0.01f)
        assertEquals(600f, state.yPx, 0.01f)
        assertEquals(UrxrPointerTarget.HELIX_UI, state.pointerTarget)
        assertTrue(state.isLocalCursorVisible)
    }

    @Test
    fun outsideMoonlight_dispatchesHoverClickAndScrollToPresentationOnly() {
        val motions = mutableListOf<UrxrSyntheticMotion>()
        val streamEvents = mutableListOf<StreamInputEvent>()
        val controller = UrxrCursorController(
            initialViewportWidthPx = 1920f,
            initialViewportHeightPx = 1200f,
            onStreamInput = streamEvents::add,
        )
        controller.attachMotionSink(motions::add)
        motions.clear()

        controller.moveTo(200f, 300f)
        assertEquals(listOf(UrxrSyntheticMotionKind.HOVER_MOVE), motions.map { it.kind })
        assertEquals(200f, motions.single().x, 0.01f)
        assertEquals(300f, motions.single().y, 0.01f)
        assertTrue(streamEvents.isEmpty())

        motions.clear()
        controller.click()
        assertEquals(
            listOf(
                UrxrSyntheticMotionKind.DOWN,
                UrxrSyntheticMotionKind.UP,
                UrxrSyntheticMotionKind.HOVER_MOVE,
            ),
            motions.map { it.kind },
        )
        assertTrue(streamEvents.isEmpty())

        motions.clear()
        controller.scroll(dxPx = 0f, dyPx = -96f)
        assertEquals(1, motions.size)
        assertEquals(UrxrSyntheticMotionKind.SCROLL, motions.single().kind)
        assertEquals(-2f, motions.single().vScroll, 0.01f)
        assertTrue(streamEvents.isEmpty())

        // Horizontal scroll is natural, like Moonlight: dragging right gives a negative HSCROLL.
        motions.clear()
        controller.scroll(dxPx = 96f, dyPx = 0f)
        assertEquals(1, motions.size)
        assertEquals(-2f, motions.single().hScroll, 0.01f)
    }

    @Test
    fun inactiveMoonlightPanel_keepsHelixCursorVisibleForLaunchCard() {
        val motions = mutableListOf<UrxrSyntheticMotion>()
        val streamEvents = mutableListOf<StreamInputEvent>()
        val controller = UrxrCursorController(
            initialViewportWidthPx = 1920f,
            initialViewportHeightPx = 1200f,
            onStreamInput = streamEvents::add,
        )
        controller.attachMotionSink(motions::add)
        controller.setMoonlightPanel(
            bounds = UrxrRect(500f, 100f, 1400f, 1100f),
            streamActive = false,
            remoteWidth = 1920,
            remoteHeight = 1200,
        )
        motions.clear()

        controller.moveTo(900f, 500f)
        assertTrue(controller.state.value.isLocalCursorVisible)
        assertEquals(UrxrPointerTarget.HELIX_UI, controller.state.value.pointerTarget)
        assertTrue(streamEvents.isEmpty())
        assertEquals(listOf(UrxrSyntheticMotionKind.HOVER_MOVE), motions.map { it.kind })
    }

    @Test
    fun crossingActiveMoonlightBoundary_hidesLocalCursorMapsRemotePositionAndTicksHapticBothWays() {
        val motions = mutableListOf<UrxrSyntheticMotion>()
        val streamEvents = mutableListOf<StreamInputEvent>()
        var boundaryTicks = 0
        val controller = UrxrCursorController(
            initialViewportWidthPx = 1920f,
            initialViewportHeightPx = 1200f,
            onStreamInput = streamEvents::add,
            onBoundaryCrossHaptic = { boundaryTicks++ },
        )
        controller.attachMotionSink(motions::add)
        controller.moveTo(100f, 600f)

        controller.setMoonlightPanel(
            bounds = UrxrRect(400f, 100f, 1400f, 1100f),
            streamActive = true,
            remoteWidth = 2560,
            remoteHeight = 1600,
        )
        motions.clear()
        streamEvents.clear()
        boundaryTicks = 0

        // Enter Moonlight at the exact center of the 1000x1000 panel -> (1280, 800) on 2560x1600 remote desktop.
        controller.moveTo(900f, 600f)
        assertEquals(1, boundaryTicks)
        assertFalse(controller.state.value.isLocalCursorVisible)
        assertEquals(UrxrPointerTarget.MOONLIGHT, controller.state.value.pointerTarget)
        assertEquals(listOf(UrxrSyntheticMotionKind.HOVER_EXIT), motions.map { it.kind })

        val entryPos = streamEvents.single() as StreamInputEvent.MousePosition
        assertEquals(1280.toShort(), entryPos.x)
        assertEquals(800.toShort(), entryPos.y)
        assertEquals(2560.toShort(), entryPos.referenceWidth)
        assertEquals(1600.toShort(), entryPos.referenceHeight)

        // Move and click inside Moonlight: no extra boundary ticks, no Presentation hover leaks.
        motions.clear()
        streamEvents.clear()
        controller.moveTo(1150f, 850f)
        controller.click()
        controller.rightClick()
        controller.scroll(dxPx = 0f, dyPx = 30f)

        assertEquals(1, boundaryTicks)
        assertTrue(motions.isEmpty())
        assertTrue(streamEvents.any { it == StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_LEFT, true) })
        assertTrue(streamEvents.any { it == StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_LEFT, false) })
        assertTrue(streamEvents.any { it == StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_RIGHT, true) })
        assertTrue(streamEvents.any { it == StreamInputEvent.MouseButton(StreamInputEvent.MouseButton.BUTTON_RIGHT, false) })
        assertTrue(streamEvents.any { it is StreamInputEvent.HighResScroll && it.amount == 120.toShort() })

        // Cross out of Moonlight back into Helix UI.
        streamEvents.clear()
        controller.moveTo(200f, 600f)
        assertEquals(2, boundaryTicks)
        assertTrue(controller.state.value.isLocalCursorVisible)
        assertEquals(UrxrPointerTarget.HELIX_UI, controller.state.value.pointerTarget)
        assertTrue(streamEvents.isEmpty())
        assertEquals(
            listOf(UrxrSyntheticMotionKind.HOVER_ENTER, UrxrSyntheticMotionKind.HOVER_MOVE),
            motions.map { it.kind },
        )
    }

    @Test
    fun viewportClamping_andRecenterAndDockJump() {
        val controller = UrxrCursorController(initialViewportWidthPx = 1920f, initialViewportHeightPx = 1200f)
        controller.setDockBounds(UrxrRect(700f, 16f, 1220f, 72f))

        controller.moveTo(-500f, 5000f)
        assertEquals(0f, controller.state.value.xPx, 0.01f)
        assertEquals(1199f, controller.state.value.yPx, 0.01f)

        controller.focusDock()
        assertEquals(960f, controller.state.value.xPx, 0.01f)
        assertEquals(44f, controller.state.value.yPx, 0.01f)
        assertEquals(1, controller.state.value.dockFocusCount)

        controller.moveTo(50f, 50f)
        controller.recenter()
        assertEquals(960f, controller.state.value.xPx, 0.01f)
        assertEquals(600f, controller.state.value.yPx, 0.01f)
    }

    @Test
    fun keyboardAndBackRouting_followsPanelUnderCursor() {
        val streamEvents = mutableListOf<StreamInputEvent>()
        val terminalStrings = mutableListOf<String>()
        val terminalSpecials = mutableListOf<SpecialTerminalKey>()
        val keyCodes = mutableListOf<Int>()

        val controller = UrxrCursorController(
            initialViewportWidthPx = 1920f,
            initialViewportHeightPx = 1200f,
            onStreamInput = streamEvents::add,
            onTerminalInput = terminalStrings::add,
            onTerminalSpecialKey = terminalSpecials::add,
        )
        controller.attachKeySink { code, _ ->
            keyCodes.add(code)
            true
        }
        controller.setTerminalPanel(UrxrRect(0f, 80f, 500f, 1180f))
        controller.setMoonlightPanel(UrxrRect(520f, 80f, 1400f, 1180f), streamActive = true)

        // Open keyboard over Terminal -> sends characters and Enter to TerminalViewModel.
        controller.moveTo(200f, 400f)
        controller.toggleKeyboard()
        assertTrue(controller.state.value.keyboardVisible)
        assertEquals(UrxrKeyboardTarget.TERMINAL, controller.state.value.keyboardTarget)
        controller.sendKeyboardChar('l')
        controller.sendKeyboardEnter()
        assertEquals(listOf("l"), terminalStrings)
        assertEquals(listOf(SpecialTerminalKey.ENTER), terminalSpecials)

        // First Back closes the keyboard overlay rather than popping the underlying route.
        controller.performBack()
        assertFalse(controller.state.value.keyboardVisible)
        assertTrue(keyCodes.isEmpty())

        // Second Back with no overlays open dispatches KEYCODE_BACK to the Presentation key sink.
        controller.performBack()
        assertEquals(listOf(UrxrCursorController.KEYCODE_BACK), keyCodes)

        // Open keyboard over active Moonlight -> restores local cursor for key tapping and routes keys to Moonlight.
        controller.moveTo(900f, 500f)
        assertFalse(controller.state.value.isLocalCursorVisible)
        streamEvents.clear()
        controller.toggleKeyboard()
        assertTrue(controller.state.value.isLocalCursorVisible)
        assertEquals(UrxrKeyboardTarget.MOONLIGHT, controller.state.value.keyboardTarget)
        controller.sendKeyboardChar('a')
        assertEquals(2, streamEvents.filterIsInstance<StreamInputEvent.Key>().size)
    }

    @Test
    fun fitAspectRect_letterboxesAndPillarboxesContainer() {
        val wideBox = UrxrRect(0f, 0f, 2000f, 1000f)
        val fitted16by10 = fitAspectRect(wideBox, 1.6f)
        assertEquals(1600f, fitted16by10.width, 0.01f)
        assertEquals(1000f, fitted16by10.height, 0.01f)
        assertEquals(200f, fitted16by10.left, 0.01f)

        val tallBox = UrxrRect(100f, 50f, 900f, 1050f)
        val fitted16by9 = fitAspectRect(tallBox, 16f / 9f)
        assertEquals(800f, fitted16by9.width, 0.01f)
        assertEquals(450f, fitted16by9.height, 0.01f)
        assertEquals(325f, fitted16by9.top, 0.01f)
    }

    @Test
    fun trackpadGestures_oneFingerMoveTapAndOneSecondRestCheatSheet() {
        val actions = mutableListOf<TrackpadAction>()
        val machine = TrackpadGestureMachine(
            viewportWidthPx = 1080f,
            viewportHeightPx = 2400f,
            edgeBandPx = 100f,
            bottomBandPx = 150f,
            bandsTopPx = 300f,
            tapSlopPx = 16f,
        )

        // Quick 1-finger tap -> LeftClick
        machine.onFirstDown(500f, 1000f, uptimeMs = 0L)
        machine.onAllReleased(uptimeMs = 120L, onAction = actions::add)
        assertTrue(actions.contains(TrackpadAction.LeftClick))

        // 1-second stationary rest -> reveals cheat sheet, release hides without clicking
        actions.clear()
        machine.onFirstDown(500f, 1000f, uptimeMs = 1000L)
        assertEquals(1000L, machine.remainingRestMs(1000L))
        assertEquals(0L, machine.remainingRestMs(2000L))
        machine.triggerRestCheatSheet(actions::add)
        assertTrue(actions.contains(TrackpadAction.SetCheatSheet(true)))
        machine.onAllReleased(uptimeMs = 2200L, onAction = actions::add)
        assertTrue(actions.contains(TrackpadAction.SetCheatSheet(false)))
        assertFalse(actions.contains(TrackpadAction.LeftClick))

        // Dragging from 1-second rest dismisses cheat sheet and moves cursor
        actions.clear()
        machine.onFirstDown(500f, 1000f, uptimeMs = 3000L)
        machine.triggerRestCheatSheet(actions::add)
        actions.clear()
        machine.onPointerEvent(listOf(540f to 1000f), uptimeMs = 4100L, onAction = actions::add)
        assertTrue(actions.contains(TrackpadAction.SetCheatSheet(false)))
        assertTrue(actions.any { it is TrackpadAction.MoveCursor && it.dxPx > 0f })
    }

    @Test
    fun trackpadGestures_twoFingerScrollAndRightClickAndThumbEdges() {
        val actions = mutableListOf<TrackpadAction>()
        val machine = TrackpadGestureMachine(
            viewportWidthPx = 1080f,
            viewportHeightPx = 2400f,
            edgeBandPx = 100f,
            bottomBandPx = 150f,
            bandsTopPx = 300f,
            tapSlopPx = 16f,
        )

        // 2-finger tap -> RightClick
        machine.onFirstDown(400f, 1000f, uptimeMs = 0L)
        machine.onPointerEvent(listOf(400f to 1000f, 600f to 1000f), uptimeMs = 20L, onAction = actions::add)
        machine.onAllReleased(uptimeMs = 150L, onAction = actions::add)
        assertTrue(actions.contains(TrackpadAction.RightClick))
        assertFalse(actions.contains(TrackpadAction.LeftClick))

        // 2-finger drag -> Scroll
        actions.clear()
        machine.onFirstDown(400f, 1000f, uptimeMs = 200L)
        machine.onPointerEvent(listOf(400f to 1000f, 600f to 1000f), uptimeMs = 210L, onAction = actions::add)
        machine.onPointerEvent(listOf(400f to 1080f, 600f to 1080f), uptimeMs = 260L, onAction = actions::add)
        machine.onAllReleased(uptimeMs = 300L, onAction = actions::add)
        assertTrue(actions.any { it is TrackpadAction.Scroll && it.dyPx > 0f })
        assertFalse(actions.contains(TrackpadAction.RightClick))

        // Thumb edge zones: left=Back, right=Dock (excluding top-end exit clearance), bottom=Keyboard
        actions.clear()
        machine.onFirstDown(30f, 1200f, uptimeMs = 400L)
        machine.onPointerEvent(listOf(80f to 1200f), uptimeMs = 450L, onAction = actions::add)
        machine.onAllReleased(uptimeMs = 480L, onAction = actions::add)
        assertEquals(1, actions.count { it == TrackpadAction.EdgeBack })

        actions.clear()
        machine.onFirstDown(1050f, 1200f, uptimeMs = 500L)
        machine.onAllReleased(uptimeMs = 600L, onAction = actions::add)
        assertEquals(1, actions.count { it == TrackpadAction.EdgeDock })

        // Above the side bands (the button row and the gap under it) is not an edge zone.
        assertEquals(
            TrackpadEdgeZone.NONE,
            classifyTrackpadEdgeZone(
                xPx = 1050f,
                yPx = 60f,
                widthPx = 1080f,
                heightPx = 2400f,
                edgeBandPx = 100f,
                bottomBandPx = 150f,
                bandsTopPx = 300f,
            ),
        )

        actions.clear()
        machine.onFirstDown(540f, 2360f, uptimeMs = 700L)
        machine.onPointerEvent(listOf(540f to 2300f), uptimeMs = 740L, onAction = actions::add)
        machine.onAllReleased(uptimeMs = 780L, onAction = actions::add)
        assertEquals(1, actions.count { it == TrackpadAction.EdgeKeyboard })
    }

    @Test
    fun volumeDownHoldTracker_firesOncePerLongPress() {
        val tracker = VolumeDownHoldTracker(holdThresholdMs = 500L)
        var recenters = 0

        assertTrue(tracker.onKeyDown(VolumeDownHoldTracker.KEYCODE_VOLUME_DOWN, 1000L, false) { recenters++ })
        assertEquals(0, recenters)
        assertTrue(tracker.onKeyDown(VolumeDownHoldTracker.KEYCODE_VOLUME_DOWN, 1550L, false) { recenters++ })
        assertEquals(1, recenters)
        assertTrue(tracker.onKeyDown(VolumeDownHoldTracker.KEYCODE_VOLUME_DOWN, 1800L, true) { recenters++ })
        assertEquals(1, recenters)
        assertTrue(tracker.onKeyUp(VolumeDownHoldTracker.KEYCODE_VOLUME_DOWN))
        assertTrue(tracker.onKeyDown(VolumeDownHoldTracker.KEYCODE_VOLUME_DOWN, 2000L, true) { recenters++ })
        assertEquals(2, recenters)
    }

    @Test
    fun urxrCockpitLayout_settingsTakeTheRightColumnAndGiveItBack() {
        fun right(settingsOpen: Boolean) = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = false,
            mediaExpanded = false,
            hasVideo = false,
            settingsOpen = settingsOpen,
        ).right
        assertEquals(UrxrRightSlot.SETTINGS, right(settingsOpen = true))
        assertEquals(UrxrRightSlot.WORKSPACE, right(settingsOpen = false))
    }

    @Test
    fun urxrCockpitLayout_houseHasTheSameRulesAsWorkspace() {
        fun right(houseRequested: Boolean = true, mediaOpen: Boolean = false, settingsOpen: Boolean = false) =
            urxrCockpitLayout(
                terminalRequested = true,
                workspaceRequested = false,
                mediaOpen = mediaOpen,
                mediaExpanded = false,
                hasVideo = false,
                settingsOpen = settingsOpen,
                houseRequested = houseRequested,
            ).right
        assertEquals(UrxrRightSlot.HOUSE, right())
        assertEquals(UrxrRightSlot.NONE, right(houseRequested = false))
        assertEquals(UrxrRightSlot.MEDIA_COMPACT, right(mediaOpen = true))
        assertEquals(UrxrRightSlot.SETTINGS, right(settingsOpen = true))
    }

    @Test
    fun urxrRightWingSlotVisible_onlyWinsWhenTheLayoutGivesTheWingTheRightColumn() {
        fun visible(right: UrxrRightSlot) = urxrRightWingSlotVisible(
            UrxrCockpitLayout(showLeftTerminal = true, center = UrxrCenterSlot.MOONLIGHT, right = right),
        )
        assertTrue(visible(UrxrRightSlot.WORKSPACE))
        assertTrue(visible(UrxrRightSlot.HOUSE))
        assertFalse(visible(UrxrRightSlot.MEDIA_COMPACT))
        assertFalse(visible(UrxrRightSlot.MOONLIGHT_COMPACT))
        assertFalse(visible(UrxrRightSlot.SETTINGS))
        assertFalse(visible(UrxrRightSlot.NONE))
    }

    @Test
    fun urxrCockpitLayout_switchesCompactAndExpandedMediaCleanly() {
        val base = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = false,
            mediaExpanded = false,
            hasVideo = false,
        )
        assertTrue(base.showLeftTerminal)
        assertEquals(UrxrCenterSlot.MOONLIGHT, base.center)
        assertEquals(UrxrRightSlot.WORKSPACE, base.right)

        val compactMedia = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = true,
            mediaExpanded = false,
            hasVideo = false,
        )
        assertTrue(compactMedia.showLeftTerminal)
        assertEquals(UrxrCenterSlot.MOONLIGHT, compactMedia.center)
        assertEquals(UrxrRightSlot.MEDIA_COMPACT, compactMedia.right)

        val expandedBrowse = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = true,
            mediaExpanded = true,
            hasVideo = false,
        )
        assertTrue(expandedBrowse.showLeftTerminal)
        assertEquals(UrxrCenterSlot.MEDIA, expandedBrowse.center)
        assertEquals(UrxrRightSlot.MOONLIGHT_COMPACT, expandedBrowse.right)

        val activeVideo = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = true,
            mediaExpanded = false,
            hasVideo = true,
        )
        assertFalse(activeVideo.showLeftTerminal)
        assertEquals(UrxrCenterSlot.MEDIA, activeVideo.center)
        assertEquals(UrxrRightSlot.MOONLIGHT_COMPACT, activeVideo.right)
    }

    @Test
    fun urxrCockpitLayout_settingsTakeTheRight_andTheVideoKeepsTheCentre() {
        val settingsOverMedia = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = true,
            mediaExpanded = false,
            hasVideo = false,
            settingsOpen = true,
        )
        assertEquals(UrxrCenterSlot.MOONLIGHT, settingsOverMedia.center)
        assertEquals(UrxrRightSlot.SETTINGS, settingsOverMedia.right)

        val settingsBesideVideo = urxrCockpitLayout(
            terminalRequested = true,
            workspaceRequested = true,
            mediaOpen = true,
            mediaExpanded = false,
            hasVideo = true,
            settingsOpen = true,
        )
        assertEquals(UrxrCenterSlot.MEDIA, settingsBesideVideo.center)
        assertEquals(UrxrRightSlot.SETTINGS, settingsBesideVideo.right)
    }
}
