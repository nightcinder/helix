package com.onyxlens.helix.ui.house

import com.onyxlens.helix.house.DoorKind
import com.onyxlens.helix.house.HouseLink
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.HouseUiState
import com.onyxlens.helix.house.LevelKind
import com.onyxlens.helix.house.RoomControl
import com.onyxlens.helix.house.lamps

internal fun levelText(tile: HouseTile.Level, percent: Int): String = when {
    !tile.answers -> "No response"
    tile.kind == LevelKind.CURTAIN -> curtainText(percent)
    percent == 0 -> "Off"
    tile.dimmable -> "$percent%"
    else -> "On"
}

private fun curtainText(percent: Int): String = when (percent) {
    0 -> "Closed"
    FULLY_OPEN -> "Open"
    else -> "$percent% open"
}

private const val FULLY_OPEN = 100

/** "Off" is said only when every lamp answers: nobody knows whether a lamp without an answer is on. */
private fun HouseUiState.lightsLine(lamps: List<HouseTile.Level>, allOff: String): String {
    val on = lit(lamps).size
    val silent = lamps.count { !it.answers }
    return when {
        on == 1 -> "1 light on"
        on > 1 -> "$on lights on"
        silent == 1 -> "1 light does not answer"
        silent > 1 -> "$silent lights do not answer"
        else -> allOff
    }
}

private fun HouseUiState.lit(lamps: List<HouseTile.Level>): List<HouseTile.Level> =
    lamps.filter { it.answers && shownPercent(it) > 0 }

internal fun HouseUiState.roomSummary(room: HouseRoom): RoomSummary {
    val lit = lit(room.lamps)
    val problems = (if (room.wholeHouse) rooms else listOf(room)).flatMap { it.tiles }.mapNotNull(::problem)
    return when {
        problems.isNotEmpty() && (room.wholeHouse || room.lamps.isEmpty()) ->
            RoomSummary(problems.joinToString(", "), warning = true)
        room.wholeHouse -> RoomSummary(wholeHouseLights() ?: "No lights")
        lit.size == 1 -> lit.single().let { lamp ->
            RoomSummary("${lamp.name} ${levelText(lamp, shownPercent(lamp))}", lamp = lamp.kind)
        }
        room.lamps.isNotEmpty() ->
            RoomSummary(lightsLine(room.lamps, allOff = "Lights off"), lamp = lit.minOfOrNull { it.kind })
        else -> RoomSummary(room.note ?: "No lights")
    }
}

/** What needs a look, by its name. Null when nothing does. */
private fun problem(tile: HouseTile): String? = when (tile) {
    is HouseTile.Door -> if (tile.warning) "${tile.name} ${doorState(tile.kind, tile.shut).lowercase()}" else null
    is HouseTile.Status -> tile.name.takeIf { tile.warning }
    else -> null
}

/** Null while there is nothing to say: no lamps, or no house that answers. */
internal fun HouseUiState.wholeHouseLights(): String? {
    val lamps = rooms.flatMap { it.lamps }
    return if (link != HouseLink.LIVE || lamps.isEmpty()) null else lightsLine(lamps, allOff = "All lights are off")
}

/** Under the name of the room. The hold line shows only when the house says that somebody set the room by hand. */
internal fun HouseUiState.roomLine(room: HouseRoom): String? {
    val control = room.control
    return when {
        control is RoomControl.Held -> "Set by ${control.by}" + control.until?.let { " until $it" }.orEmpty()
        room.note != null -> room.note
        room.wholeHouse || room.lamps.isEmpty() -> null
        else -> lightsLine(room.lamps, allOff = "Lights off")
    }
}

internal fun doorState(kind: DoorKind, shut: Boolean): String = when (kind) {
    DoorKind.DOOR -> if (shut) "Closed" else "Open"
    DoorKind.LOCK -> if (shut) "Locked" else "Unlocked"
}

/** While a door is on its way it is not there yet, and the tile must not say so. */
internal fun doorMoving(kind: DoorKind, shut: Boolean): String = when (kind) {
    DoorKind.DOOR -> if (shut) "Closing" else "Opening"
    DoorKind.LOCK -> if (shut) "Locking" else "Unlocking"
}

internal fun doorAction(kind: DoorKind, shut: Boolean): String = when (kind) {
    DoorKind.DOOR -> if (shut) "Close" else "Open"
    DoorKind.LOCK -> if (shut) "Lock" else "Unlock"
}
