package com.onyxlens.helix.house

import androidx.compose.runtime.Immutable
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

private const val LEVEL_STEP = 5
private const val FULL = 100
private const val FIRST_ON_LEVEL = 50

/** A level as a click can set it: in steps of 5. */
internal fun levelStep(percent: Float): Int =
    ((percent / LEVEL_STEP).roundToInt() * LEVEL_STEP).coerceIn(0, FULL)

internal val HouseRoom.lamps: List<HouseTile.Level>
    get() = tiles.filterIsInstance<HouseTile.Level>().filter { it.kind.lamp }

internal val HouseRoom.dimmableLamps: List<HouseTile.Level>
    get() = lamps.filter { it.dimmable && it.answers }

/** One bar for all lamps of a room. */
@Immutable
data class AllLights(val percent: Int, val tick: Int?)

/** Null for a room with fewer than two dimmable lamps: the bar of its one lamp is the bar of the room. */
internal fun HouseUiState.allLights(room: HouseRoom): AllLights? {
    val lamps = room.dimmableLamps
    if (lamps.size < 2) return null
    val percent = lamps.maxOf { shownPercent(it) }
    val reported = lamps.maxOf { it.percent }
    return AllLights(percent, reported.takeIf { it != percent })
}

/**
 * The levels that bring the brightest lamp to [percent] and keep the balance between the lamps. A lamp that is off
 * stays off, unless all are; a lamp that is on does not go out before the last one.
 */
internal fun balancedLevels(levels: Map<String, Int>, percent: Int): Map<String, Int> {
    val brightest = levels.values.maxOrNull() ?: 0
    return when {
        percent == 0 -> levels.mapValues { 0 }
        brightest == 0 -> levels.mapValues { percent }
        else -> levels.mapValues { (_, level) ->
            if (level == 0) 0 else levelStep(level * percent / brightest.toFloat()).coerceAtLeast(LEVEL_STEP)
        }
    }
}

/** What can be asked of lamps and curtains, one at a time and together. */
class HouseLights internal constructor(
    private val uiState: StateFlow<HouseUiState>,
    private val commands: HouseCommands,
) {
    /** The level each lamp had when it was last on, so that it comes back at that level. */
    private val lastOn = mutableMapOf<String, Int>()

    internal fun remember(rooms: List<HouseRoom>) =
        rooms.flatMap { it.lamps }.filter { it.percent > 0 }.forEach { lastOn[it.id] = it.percent }

    internal fun forget() = lastOn.clear()

    fun set(id: String, percent: Int) = commands.set(id, HouseValue.Level(percent.coerceIn(0, FULL)))

    fun toggle(id: String) {
        val state = uiState.value
        val tile = state.rooms.tile(id) as? HouseTile.Level ?: return
        set(id, if (state.shownPercent(tile) > 0) 0 else onLevel(tile))
    }

    private fun onLevel(tile: HouseTile.Level): Int =
        if (tile.kind.lamp && tile.dimmable) lastOn[tile.id] ?: FIRST_ON_LEVEL else FULL

    fun setAll(roomId: String, percent: Int) {
        val state = uiState.value
        val levels = lampsOf(roomId).associate { it.id to state.shownPercent(it) }
        balancedLevels(levels, percent).forEach { (id, level) -> set(id, level) }
    }

    fun toggleAll(roomId: String) {
        val state = uiState.value
        val lamps = lampsOf(roomId)
        val anyOn = lamps.any { state.shownPercent(it) > 0 }
        lamps.forEach { set(it.id, if (anyOn) 0 else onLevel(it)) }
    }

    private fun lampsOf(roomId: String): List<HouseTile.Level> =
        uiState.value.rooms.firstOrNull { it.id == roomId }?.dimmableLamps.orEmpty()

    /** Every lamp in the house. One that does not answer is left alone. */
    fun turnAllOff() = uiState.value.rooms.flatMap { it.lamps }.forEach { set(it.id, 0) }
}
