package com.onyxlens.helix.ui.house

import com.onyxlens.helix.house.DoorKind
import com.onyxlens.helix.house.HouseLink
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.HouseUiState
import com.onyxlens.helix.house.LevelKind
import com.onyxlens.helix.house.RoomControl
import com.onyxlens.helix.house.lamp
import com.onyxlens.helix.house.withReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HouseTextTest {

    private fun state(vararg rooms: HouseRoom) = HouseUiState().withReport(rooms.toList())

    @Test
    fun levels_inWords() {
        assertEquals("45%", levelText(lamp("a", 45), 45))
        assertEquals("Off", levelText(lamp("a", 45), 0))
        assertEquals("On", levelText(HouseTile.Level("a", "A", 100, dimmable = false), 100))
        assertEquals("No response", levelText(lamp("a", 45).copy(answers = false), 45))
        val curtain = lamp("c", 0, LevelKind.CURTAIN)
        assertEquals(listOf("Closed", "25% open", "Open"), listOf(0, 25, 100).map { levelText(curtain, it) })
    }

    @Test
    fun aRoom_isSummedUpInWords_andTheDotOnlyRepeatsIt() {
        val one = HouseRoom("r", "R", listOf(lamp("a", 45, LevelKind.NEUTRAL_LAMP), lamp("b", 0)))
        assertEquals(RoomSummary("A 45%", lamp = LevelKind.NEUTRAL_LAMP), state(one).roomSummary(one))
        val two = HouseRoom("r", "R", listOf(lamp("a", 45), lamp("b", 5)))
        assertEquals(RoomSummary("2 lights on", lamp = LevelKind.WARM_LAMP), state(two).roomSummary(two))
        val dark = HouseRoom("r", "R", listOf(lamp("a", 0)))
        assertEquals(RoomSummary("Lights off"), state(dark).roomSummary(dark))
        val none = HouseRoom("r", "R", listOf(lamp("c", 100, LevelKind.CURTAIN)))
        assertEquals(RoomSummary("No lights"), state(none).roomSummary(none))
    }

    @Test
    fun aLampWithoutAnAnswer_isNotCalledOff() {
        val room = HouseRoom("r", "R", listOf(lamp("a", 0), lamp("b", 80).copy(answers = false)))
        assertEquals(RoomSummary("1 light does not answer"), state(room).roomSummary(room))
        assertEquals("1 light does not answer", state(room).wholeHouseLights())
    }

    @Test
    fun theWholeHouse_namesWhatNeedsALook() {
        val whole = HouseRoom(
            "whole",
            "Whole house",
            listOf(HouseTile.Door("d", "Side door", DoorKind.DOOR, shut = false, warning = true)),
            wholeHouse = true,
        )
        val room = HouseRoom("r", "R", listOf(lamp("a", 45), HouseTile.Status("s", "Filter is full", warning = true)))
        val state = state(whole, room)
        assertEquals(RoomSummary("Side door open, Filter is full", warning = true), state.roomSummary(whole))
        assertEquals("1 light on", state.wholeHouseLights())
        // A room with lamps keeps its lamps in the rail.
        assertEquals("A 45%", state.roomSummary(room).text)
    }

    @Test
    fun nothingIsSaidAboutLights_withoutAHouseThatAnswers() {
        assertNull(HouseUiState(link = HouseLink.UNREACHABLE).wholeHouseLights())
        assertNull(state(HouseRoom("r", "R", emptyList())).wholeHouseLights())
    }

    @Test
    fun theHoldLine_saysOnlyWhatTheHouseSays() {
        val room = HouseRoom("r", "R", listOf(lamp("a", 45)))
        assertEquals("1 light on", state(room).roomLine(room))
        val held = room.copy(control = RoomControl.Held("the wall switch"))
        assertEquals("Set by the wall switch", state(held).roomLine(held))
        val timed = room.copy(control = RoomControl.Held("the wall switch", until = "9:00 PM"))
        assertEquals("Set by the wall switch until 9:00 PM", state(timed).roomLine(timed))
    }

    @Test
    fun columns_startWithTheWholeHouse_andLoseNoRoom() {
        val whole = HouseRoom("whole", "Whole house", emptyList(), wholeHouse = true)
        val rooms = listOf(whole) + (1..7).map { n -> HouseRoom("r$n", "R$n", List(n) { lamp("l$n$it", 0) }) }
        for (count in 1..4) {
            val columns = houseColumns(rooms, count)
            assertEquals(rooms.toSet(), columns.flatten().toSet())
            assertEquals(rooms.size, columns.flatten().size)
            if (count > 1) assertEquals(listOf(whole), columns.first())
        }
    }
}
