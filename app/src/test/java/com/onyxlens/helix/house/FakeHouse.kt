package com.onyxlens.helix.house

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout

/** A house that does nothing by itself. The test says what it reports. */
class FakeHouse(rooms: List<HouseRoom>) : HouseSource {
    override val state = MutableStateFlow<HouseState>(HouseState.Live(rooms))
    val sent = mutableListOf<Pair<String, HouseValue>>()
    var refuses = false

    /** While set, a command waits here before it goes out. */
    var gate: CompletableDeferred<Unit>? = null

    /** While set, the house gives up by itself after this time. */
    var ownLimitMs: Long? = null
    var reconnects = 0

    override suspend fun set(id: String, value: HouseValue) {
        ownLimitMs?.let { withTimeout(it) { awaitCancellation() } }
        gate?.await()
        check(!refuses) { "refused" }
        sent += id to value
    }

    override fun reconnect() {
        reconnects++
    }

    fun reports(id: String, percent: Int) = change(id) { (it as HouseTile.Level).copy(percent = percent) }

    fun reportsDoor(id: String, shut: Boolean) = change(id) { (it as HouseTile.Door).copy(shut = shut) }

    private fun change(id: String, new: (HouseTile) -> HouseTile) = state.update { state ->
        val rooms = (state as HouseState.Live).rooms
        HouseState.Live(
            rooms.map { room -> room.copy(tiles = room.tiles.map { if (it.id == id) new(it) else it }) },
        )
    }
}

class FakeRoomStore(var roomId: String? = null) : HouseRoomStore {
    override suspend fun read(): String? = roomId
    override suspend fun write(roomId: String) {
        this.roomId = roomId
    }
}

fun lamp(id: String, percent: Int, kind: LevelKind = LevelKind.WARM_LAMP) =
    HouseTile.Level(id, id.replaceFirstChar(Char::uppercase), percent, kind)
