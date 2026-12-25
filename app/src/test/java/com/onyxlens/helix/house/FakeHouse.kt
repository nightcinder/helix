package com.onyxlens.helix.house

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.rules.TestWatcher
import org.junit.runner.Description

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

    fun answers(id: String, answers: Boolean) = change(id) { (it as HouseTile.Level).copy(answers = answers) }

    /** Reports every lamp as it was asked to be, one after the other. */
    fun follows() {
        val asked = sent.toList()
        sent.clear()
        asked.forEach { (id, value) -> reports(id, (value as HouseValue.Level).percent) }
    }

    fun reportsRooms(new: (HouseRoom) -> HouseRoom) = state.update { state ->
        HouseState.Live((state as HouseState.Live).rooms.map(new))
    }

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

/** The tiles and rooms that say "Didn't change". */
val HouseUiState.failed: Set<String> get() = things.filterValues { it.failure != null }.keys

/** The tiles and rooms with a command that the house has not answered. */
val HouseUiState.going: Set<String> get() = things.filterValues { it.going != null }.keys

/** The main thread of a test that decides when time passes. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainRule(val dispatcher: TestDispatcher = UnconfinedTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

@OptIn(ExperimentalCoroutinesApi::class)
fun TestScope.pass(ms: Long) {
    advanceTimeBy(ms)
    runCurrent()
}

fun HouseViewModel.level(id: String): Int = (uiState.value.shown(id) as HouseValue.Level).percent

fun lamp(id: String, percent: Int, kind: LevelKind = LevelKind.WARM_LAMP) =
    HouseTile.Level(id, id.replaceFirstChar(Char::uppercase), percent, kind)
