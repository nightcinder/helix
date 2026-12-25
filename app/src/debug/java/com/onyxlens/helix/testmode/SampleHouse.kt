package com.onyxlens.helix.testmode

import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseSource
import com.onyxlens.helix.house.HouseState
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.HouseValue
import com.onyxlens.helix.house.RoomControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * A house for test mode. It lives in memory: a command changes it after a moment, and it starts over with the
 * process. Some of it is awkward on purpose, see `docs/testing.md`.
 */
internal class SampleHouse(
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) : HouseSource {

    /** What the house is, also while the app cannot see it. */
    private var rooms = sampleRooms()

    private val _state = MutableStateFlow<HouseState>(HouseState.Live(rooms))
    override val state: StateFlow<HouseState> = _state.asStateFlow()

    override suspend fun set(id: String, value: HouseValue) {
        check(_state.value is HouseState.Live) { "The house cannot be reached" }
        scope.launch {
            delay(if (id == LATE_LAMP) LATE_REPORT_MS else REPORT_MS)
            when {
                id == CONNECTION && value == HouseValue.Choice(LOST) -> lose()
                id != SILENT_LAMP -> report(id, value)
            }
        }
    }

    override fun reconnect() {
        if (!startConnecting()) return
        scope.launch {
            delay(CONNECT_MS)
            connected()
        }
    }

    @Synchronized
    private fun report(id: String, value: HouseValue) {
        rooms = rooms.map { room -> room.with(id, value) }
        if (_state.value is HouseState.Live) _state.value = HouseState.Live(rooms)
    }

    @Synchronized
    private fun lose() {
        _state.value = HouseState.Unreachable(lastUpdateMs = now())
    }

    /** False when it is connected or on its way already. */
    @Synchronized
    private fun startConnecting(): Boolean {
        if (_state.value !is HouseState.Unreachable) return false
        _state.value = HouseState.Connecting
        return true
    }

    @Synchronized
    private fun connected() {
        _state.value = HouseState.Live(rooms)
    }

    companion object {
        const val REPORT_MS = 400L

        /** Longer than the app waits for a report. */
        const val LATE_REPORT_MS = 7_000L
        const val CONNECT_MS = 2_000L

        const val LATE_LAMP = "bench-lamp"
        const val SILENT_LAMP = "shelf-lamp"
        const val CONNECTION = "connection"
        const val LOST = "lost"
    }
}

private fun HouseRoom.with(id: String, value: HouseValue): HouseRoom = copy(
    control = if (this.id == id && value == HouseValue.Automatic) RoomControl.Automatic else control,
    tiles = tiles.map { if (it.id == id) it.with(value) else it },
)

/** A value that does not fit the tile changes nothing. */
private fun HouseTile.with(value: HouseValue): HouseTile = when {
    this is HouseTile.Level && value is HouseValue.Level -> copy(percent = value.percent)
    this is HouseTile.Stepper && value is HouseValue.Number -> copy(number = value.number)
    // What was wrong with a door is about how it stood before.
    this is HouseTile.Door && value is HouseValue.Shut -> copy(shut = value.shut, note = null, warning = false)
    this is HouseTile.Scene && value is HouseValue.Choice -> copy(activeId = value.optionId)
    else -> this
}
