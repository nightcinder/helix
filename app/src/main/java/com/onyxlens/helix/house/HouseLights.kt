package com.onyxlens.helix.house

import androidx.compose.runtime.Immutable
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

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

/** Lamps that are only on or off. A bar cannot dim them, but it can turn them off. */
internal val HouseRoom.switchedLamps: List<HouseTile.Level>
    get() = lamps.filter { !it.dimmable && it.answers }

/**
 * One bar for all lamps of a room that answer. [percent] is the level of the brightest lamp that can dim. [on] is also
 * true when only a lamp that cannot dim is on.
 */
@Immutable
data class AllLights(val percent: Int, val tick: Int?, val on: Boolean = percent > 0)

/** Null for a room with fewer than two dimmable lamps: the bar of its one lamp is the bar of the room. */
internal fun HouseUiState.allLights(room: HouseRoom): AllLights? {
    val lamps = room.dimmableLamps
    if (lamps.size < 2) return null
    val percent = lamps.maxOf { shownPercent(it) }
    val reported = lamps.maxOf { it.percent }
    val on = percent > 0 || room.switchedLamps.any { shownPercent(it) > 0 }
    return AllLights(percent, reported.takeIf { it != percent }, on)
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

/**
 * A lamp that was off in this balance and is on in [shown] was turned on together with the others. It follows the bar
 * from now on, as the brightest does, and the others keep their balance.
 */
private fun Map<String, Int>.joinedBy(shown: Map<String, Int>): Map<String, Int> {
    val brightest = values.max()
    return mapValues { (id, level) -> if (level == 0 && (shown[id] ?: 0) > 0) brightest else level }
}

/** What can be asked of lamps and curtains, one at a time and together. */
class HouseLights internal constructor(
    private val uiState: MutableStateFlow<HouseUiState>,
    private val commands: HouseCommands,
) {
    /** The level each lamp had when it was last on, so that it comes back at that level. */
    private val lastOn = mutableMapOf<String, Int>()

    internal fun remember(rooms: List<HouseRoom>) =
        rooms.flatMap { it.lamps }.filter { it.percent > 0 }.forEach { lastOn[it.id] = it.percent }

    internal fun forget() = lastOn.clear()

    /** Sets one lamp or curtain by itself. For a lamp that is a new balance with the others in its room. */
    fun set(id: String, percent: Int) {
        uiState.update { state -> state.copy(balances = state.balances.filterValues { id !in it }) }
        ask(id, percent)
    }

    private fun ask(id: String, percent: Int) = commands.set(id, HouseValue.Level(percent.coerceIn(0, FULL)))

    fun toggle(id: String) {
        val state = uiState.value
        val tile = state.rooms.tile(id) as? HouseTile.Level ?: return
        set(id, if (state.shownPercent(tile) > 0) 0 else onLevel(tile))
    }

    private fun onLevel(tile: HouseTile.Level): Int =
        if (tile.kind.lamp && tile.dimmable) lastOn[tile.id] ?: FIRST_ON_LEVEL else FULL

    /** [percent] is for the brightest lamp. Lamps that cannot dim follow only when all go off. */
    fun setAll(roomId: String, percent: Int) {
        val room = room(roomId) ?: return
        balancedLevels(keepBalance(room), percent)
            // A lamp that stays off is not asked anything.
            .filterValues { it > 0 || percent == 0 }
            .forEach { (id, level) -> ask(id, level) }
        if (percent == 0) room.switchedLamps.forEach { ask(it.id, 0) }
    }

    /** Every lamp of the room that answers. */
    fun toggleAll(roomId: String) {
        val state = uiState.value
        val room = room(roomId) ?: return
        val lamps = room.dimmableLamps + room.switchedLamps
        val anyOn = lamps.any { state.shownPercent(it) > 0 }
        keepBalance(room)
        lamps.forEach { ask(it.id, if (anyOn) 0 else onLevel(it)) }
    }

    private fun room(id: String): HouseRoom? = uiState.value.rooms.firstOrNull { it.id == id }

    /**
     * The levels from before the lamps of [room] were first moved together. At a low level all lamps read the same, so
     * their balance cannot be read back from them. What ends a balance is in [HouseUiState.withReport] and [set].
     */
    private fun keepBalance(room: HouseRoom): Map<String, Int> {
        val state = uiState.value
        val shown = room.dimmableLamps.associate { it.id to state.shownPercent(it) }
        val balance = state.balances[room.id]?.takeIf { kept -> kept.values.any { it > 0 } }?.joinedBy(shown) ?: shown
        uiState.update { it.copy(balances = it.balances + (room.id to balance)) }
        return balance
    }

    /** Every lamp in the house. One that does not answer is left alone. */
    fun turnAllOff() = uiState.value.rooms.forEach { room ->
        keepBalance(room)
        room.lamps.forEach { ask(it.id, 0) }
    }
}
