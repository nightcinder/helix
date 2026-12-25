package com.onyxlens.helix.ui.cockpit

import androidx.compose.ui.unit.Constraints
import com.onyxlens.helix.core.model.StreamConnectionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val GAP = 4

/** The rules by which a dock gives its items their widths. */
class DockFitTest {

    private val tabs = DockItemWidths(smallest = 160, full = 360, rank = DockRank.TABS)
    private val display = DockItemWidths(smallest = 0, full = 140, rank = DockRank.DISPLAY)
    private val chip = DockItemWidths(smallest = 48, full = 200, flexible = true)
    private val media = DockItemWidths(smallest = 48, full = 96)
    private val alerts = DockItemWidths(smallest = 80, full = 124)
    private val controls = DockItemWidths(smallest = 152, full = 344, rank = DockRank.STREAM)
    private val menu = DockItemWidths(smallest = 48, full = 48)
    private val header = listOf(tabs, display, chip, media, alerts, controls, menu)

    /** Which of [tabs], [display], [media], [alerts] and [controls] have their full width. */
    private fun shown(room: Int): String {
        val widths = fitDockRow(header, room, GAP)
        fun whole(item: DockItemWidths) = widths[header.indexOf(item)] == item.full
        assertEquals("one rank, one look", whole(media), whole(alerts))
        return buildString {
            if (whole(media)) append("labels ")
            if (whole(controls)) append("controls ")
            if (whole(tabs)) append("tabs ")
            if (whole(display)) append("display")
        }.trim()
    }

    @Test
    fun ranksGiveWayOneAfterTheOther_andTheChipLast() {
        val order = (1600 downTo 556).map(::shown).distinct()
        assertEquals(
            listOf("labels controls tabs display", "controls tabs display", "tabs display", "display", ""),
            order,
        )
        assertEquals(chip.full, fitDockRow(header, 708, GAP)[2])
        assertEquals(chip.full - 1, fitDockRow(header, 707, GAP)[2])
    }

    @Test
    fun aRow_isNeverWiderThanItsRoom() {
        (556..1600).forEach { room ->
            assertTrue("at $room", dockRowWidth(fitDockRow(header, room, GAP), GAP) <= room)
            assertEquals("at $room", listOf(header.size), splitDock(header, room, GAP))
        }
    }

    @Test
    fun whenTheIconsAreTooWide_theTabsGetTheirOwnRow() {
        assertEquals(listOf(2, 5), splitDock(header, 555, GAP))
        assertEquals(listOf(2, 5), splitDock(header, 392, GAP))
        // Narrower than any window of the app. Then it takes more rows, and still loses nothing.
        assertEquals(listOf(2, 4, 1), splitDock(header, 391, GAP))
        assertEquals(header.size, splitDock(header, 10, GAP).sum())
    }

    @Test
    fun withoutALimit_everythingHasItsFullWidth() {
        val widths = fitDockRow(header, Constraints.Infinity, GAP)
        assertEquals(header.map { if (it.flexible) Constraints.Infinity else it.full }, widths)
    }

    @Test
    fun theRoomForTheChip_doesNotFollowItsNumbers() {
        val connected = StreamConnectionStatus.Connected
        val widest = widestChipLabel("core", connected)
        listOf(9 to 24.0, 120 to 120.0).forEach { (rtt, fps) ->
            assertTrue(widest.length >= streamChipLabel("core", rtt, connected, fps).length)
        }
        StreamConnectionStatus.entries.filter { it != connected }.forEach {
            assertEquals("core · reconnecting", widestChipLabel("core", it))
            assertTrue(streamChipLabel("core", 0, it).length <= widestChipLabel("core", it).length)
        }
    }
}
