package com.onyxlens.helix.ui.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The deck's edge zones match the drawn bands, and a band touch never reaches the cursor or a click. */
class TrackpadEdgeGeometryTest {

    private val width = 412f
    private val height = 915f
    private val sideBand = 56f
    private val bottomBand = 72f
    private val bandsTop = 128f

    private fun zone(x: Float, y: Float): TrackpadEdgeZone =
        classifyTrackpadEdgeZone(
            xPx = x,
            yPx = y,
            widthPx = width,
            heightPx = height,
            edgeBandPx = sideBand,
            bottomBandPx = bottomBand,
            bandsTopPx = bandsTop,
        )

    private fun machine() = TrackpadGestureMachine(
        viewportWidthPx = width,
        viewportHeightPx = height,
        edgeBandPx = sideBand,
        bottomBandPx = bottomBand,
        bandsTopPx = bandsTop,
        tapSlopPx = 8f,
    )

    @Test
    fun bandBoundaries_matchTheDrawnBands_andTheGapUnderTheButtonsIsNoZone() {
        // Top row and the 16 dp gap under the buttons are not an edge zone.
        assertEquals(TrackpadEdgeZone.NONE, zone(206f, 40f))
        assertEquals(TrackpadEdgeZone.NONE, zone(206f, 120f))
        assertEquals(TrackpadEdgeZone.NONE, zone(206f, 127.9f))
        assertEquals(TrackpadEdgeZone.NONE, zone(10f, 127.9f))
        assertEquals(TrackpadEdgeZone.NONE, zone(402f, 127.9f))

        // Left band: inside is x < 56, from y = 128 to just above the bottom band.
        assertEquals(TrackpadEdgeZone.LEFT_BACK, zone(0.5f, 128f))
        assertEquals(TrackpadEdgeZone.LEFT_BACK, zone(55.9f, 400f))
        assertEquals(TrackpadEdgeZone.NONE, zone(56f, 400f))
        assertEquals(TrackpadEdgeZone.NONE, zone(56.1f, 400f))
        assertEquals(TrackpadEdgeZone.LEFT_BACK, zone(10f, 842.9f))
        assertEquals(TrackpadEdgeZone.BOTTOM_KEYBOARD, zone(10f, 843f))

        // Right band: inside is x > width - 56.
        assertEquals(TrackpadEdgeZone.RIGHT_DOCK, zone(411f, 400f))
        assertEquals(TrackpadEdgeZone.RIGHT_DOCK, zone(356.1f, 400f))
        assertEquals(TrackpadEdgeZone.NONE, zone(356f, 400f))
        assertEquals(TrackpadEdgeZone.RIGHT_DOCK, zone(402f, 842.9f))
        assertEquals(TrackpadEdgeZone.BOTTOM_KEYBOARD, zone(402f, 843f))

        // Bottom band is 72 dp tall across the full width.
        assertEquals(TrackpadEdgeZone.NONE, zone(206f, 842.9f))
        assertEquals(TrackpadEdgeZone.BOTTOM_KEYBOARD, zone(206f, 843f))
        assertEquals(TrackpadEdgeZone.BOTTOM_KEYBOARD, zone(206f, 914.9f))
    }

    @Test
    fun touchesInABand_neverMoveTheCursor_orClick_outwardDragsAndLongPressesDoNothing() {
        // Inward swipe: edge action once, no cursor move or click.
        val inward = mutableListOf<TrackpadAction>()
        val machine = machine()
        machine.onFirstDown(20f, 400f, uptimeMs = 0L)
        machine.onPointerEvent(listOf(50f to 400f), uptimeMs = 20L, onAction = inward::add)
        machine.onPointerEvent(listOf(90f to 400f), uptimeMs = 30L, onAction = inward::add)
        machine.onAllReleased(uptimeMs = 80L, onAction = inward::add)
        assertEquals(1, inward.count { it == TrackpadAction.EdgeBack })
        assertTrue(inward.none { it is TrackpadAction.MoveCursor || it == TrackpadAction.LeftClick })
        assertTrue(inward.none { it is TrackpadAction.Scroll || it == TrackpadAction.RightClick })

        // Outward drag: no edge action, no move, no click.
        val outward = mutableListOf<TrackpadAction>()
        val outwardMachine = machine()
        outwardMachine.onFirstDown(30f, 400f, uptimeMs = 0L)
        outwardMachine.onPointerEvent(listOf(10f to 400f), uptimeMs = 20L, onAction = outward::add)
        outwardMachine.onAllReleased(uptimeMs = 80L, onAction = outward::add)
        assertTrue(outward.isEmpty())

        // Long press: no edge action.
        val longPress = mutableListOf<TrackpadAction>()
        val longPressMachine = machine()
        longPressMachine.onFirstDown(30f, 400f, uptimeMs = 0L)
        longPressMachine.onAllReleased(uptimeMs = 500L, onAction = longPress::add)
        assertTrue(longPress.isEmpty())

        // Tap in each band fires that band's edge action once and nothing else.
        listOf(
            Triple(20f, 400f, TrackpadAction.EdgeBack),
            Triple(392f, 400f, TrackpadAction.EdgeDock),
            Triple(206f, 880f, TrackpadAction.EdgeKeyboard),
        ).forEach { (x, y, expected) ->
            val actions = mutableListOf<TrackpadAction>()
            val tapMachine = machine()
            tapMachine.onFirstDown(x, y, uptimeMs = 0L)
            tapMachine.onAllReleased(uptimeMs = 80L, onAction = actions::add)
            assertEquals(1, actions.count { it == expected })
            assertTrue(actions.none { it is TrackpadAction.MoveCursor || it == TrackpadAction.LeftClick })
        }
    }

    @Test
    fun restInAnEdgeBand_doesNotOpenTheGuide() {
        listOf(20f to 400f, 392f to 400f, 206f to 880f).forEach { (x, y) ->
            val actions = mutableListOf<TrackpadAction>()
            val machine = machine()
            machine.onFirstDown(x, y, uptimeMs = 0L)
            assertNull(machine.remainingRestMs(2000L))
            machine.triggerRestCheatSheet(actions::add)
            assertTrue(actions.isEmpty())
            assertFalse(actions.contains(TrackpadAction.SetCheatSheet(true)))
            machine.onAllReleased(uptimeMs = 2500L, onAction = actions::add)
            assertFalse(actions.contains(TrackpadAction.SetCheatSheet(true)))
        }
    }

    @Test
    fun cancelledGesture_hidesTheGuideAndSendsNoClick() {
        // Pointer cancel after the rest opened the guide.
        val cancelActions = mutableListOf<TrackpadAction>()
        val cancelMachine = machine()
        cancelMachine.onFirstDown(206f, 500f, uptimeMs = 0L)
        cancelMachine.triggerRestCheatSheet(cancelActions::add)
        assertTrue(cancelActions.contains(TrackpadAction.SetCheatSheet(true)))
        cancelActions.clear()
        cancelMachine.onCancel(cancelActions::add)
        assertEquals(listOf(TrackpadAction.SetCheatSheet(false)), cancelActions)
        cancelActions.clear()
        cancelMachine.onAllReleased(uptimeMs = 1100L, onAction = cancelActions::add)
        assertTrue(cancelActions.isEmpty())

        // A second finger while the rest guide is open hides it and cancels the release click.
        val secondFinger = mutableListOf<TrackpadAction>()
        val secondMachine = machine()
        secondMachine.onFirstDown(206f, 500f, uptimeMs = 0L)
        secondMachine.triggerRestCheatSheet(secondFinger::add)
        assertTrue(secondFinger.contains(TrackpadAction.SetCheatSheet(true)))
        secondFinger.clear()
        secondMachine.onPointerEvent(
            listOf(206f to 500f, 300f to 500f),
            uptimeMs = 1050L,
            onAction = secondFinger::add,
        )
        assertEquals(listOf(TrackpadAction.SetCheatSheet(false)), secondFinger)
        secondFinger.clear()
        secondMachine.onAllReleased(uptimeMs = 1100L, onAction = secondFinger::add)
        assertTrue(secondFinger.isEmpty())

        // The next touch is a clean gesture again.
        val next = mutableListOf<TrackpadAction>()
        cancelMachine.onFirstDown(206f, 500f, uptimeMs = 2000L)
        cancelMachine.onAllReleased(uptimeMs = 2050L, onAction = next::add)
        assertTrue(next.contains(TrackpadAction.LeftClick))
    }
}
