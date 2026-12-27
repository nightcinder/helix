package com.onyxlens.helix.testmode

import com.onyxlens.helix.house.HouseCommands
import com.onyxlens.helix.house.HouseRoom
import com.onyxlens.helix.house.HouseRoomStore
import com.onyxlens.helix.house.HouseState
import com.onyxlens.helix.house.HouseTile
import com.onyxlens.helix.house.HouseValue
import com.onyxlens.helix.house.HouseViewModel
import com.onyxlens.helix.house.RoomControl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The sample house does what `docs/testing.md` says, seen by itself and through the window's own logic. */
@OptIn(ExperimentalCoroutinesApi::class)
class SampleHouseTest {

    private val dispatcher = StandardTestDispatcher()

    private object NoStore : HouseRoomStore {
        override suspend fun read(): String? = null
        override suspend fun write(roomId: String) = Unit
    }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.house() = SampleHouse(backgroundScope, now = { 5L })

    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun SampleHouse.rooms(): List<HouseRoom> = (state.value as HouseState.Live).rooms

    private fun SampleHouse.tile(id: String): HouseTile = rooms().flatMap { it.tiles }.first { it.id == id }

    @Test
    fun everyId_isThereOnce() {
        val ids = sampleRooms().flatMap { room -> room.tiles.map { it.id } + room.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun aCommand_isReportedAfterAMoment() = runTest(dispatcher) {
        val house = house()
        house.set("quick-lamp", HouseValue.Level(10))
        assertEquals(HouseValue.Level(60), house.tile("quick-lamp").value)
        pass(SampleHouse.REPORT_MS + 1)
        assertEquals(HouseValue.Level(10), house.tile("quick-lamp").value)
    }

    @Test
    fun theOpenGate_isFineOnceItIsClosed() = runTest(dispatcher) {
        val house = house()
        assertTrue((house.tile("side-gate") as HouseTile.Door).warning)
        house.set("side-gate", HouseValue.Shut(true))
        pass(SampleHouse.REPORT_MS + 1)
        val gate = house.tile("side-gate") as HouseTile.Door
        assertTrue(gate.shut)
        assertFalse(gate.warning)
    }

    @Test
    fun resumeNow_endsTheHold() = runTest(dispatcher) {
        val house = house()
        house.set("studio", HouseValue.Automatic)
        pass(SampleHouse.REPORT_MS + 1)
        assertEquals(RoomControl.Automatic, house.rooms().first { it.id == "studio" }.control)
    }

    @Test
    fun heatingStepperAndScene_areReported() = runTest(dispatcher) {
        val house = house()
        house.set("studio-heating", HouseValue.Number(23))
        house.set("studio-scene", HouseValue.Choice("film"))
        pass(SampleHouse.REPORT_MS + 1)
        assertEquals(HouseValue.Number(23), house.tile("studio-heating").value)
        assertEquals(HouseValue.Choice("film"), house.tile("studio-scene").value)
    }

    @Test
    fun theLateLamp_saysThatNothingChanged_andThenChangesAfterAll() = runTest(dispatcher) {
        val model = HouseViewModel(house(), flowOf(true), NoStore)
        runCurrent()
        model.lights.set(SampleHouse.LATE_LAMP, 90)
        pass(HouseCommands.REPORT_WAIT_MS + 1)
        assertTrue(model.uiState.value.hasFailed(SampleHouse.LATE_LAMP))
        pass(SampleHouse.LATE_REPORT_MS - HouseCommands.REPORT_WAIT_MS)
        assertFalse(model.uiState.value.hasFailed(SampleHouse.LATE_LAMP))
        assertEquals(HouseValue.Level(90), model.uiState.value.shown(SampleHouse.LATE_LAMP))
    }

    @Test
    fun allLightsInTheWorkshop_reachTheLampThatCannotDim() = runTest(dispatcher) {
        val house = house()
        val model = HouseViewModel(house, flowOf(true), NoStore)
        runCurrent()
        val lamps = listOf("workshop-ceiling", "workshop-shelf", "workshop-fan-light")
        for (level in listOf(0, 100)) {
            model.lights.toggleAll("workshop")
            pass(SampleHouse.REPORT_MS + 1)
            assertEquals(level, (house.tile("workshop-fan-light") as HouseTile.Level).percent)
            assertTrue(lamps.all { ((house.tile(it) as HouseTile.Level).percent > 0) == (level > 0) })
        }
    }

    @Test
    fun theSilentLamp_neverChanges() = runTest(dispatcher) {
        val model = HouseViewModel(house(), flowOf(true), NoStore)
        runCurrent()
        model.lights.set(SampleHouse.SILENT_LAMP, 90)
        pass(60_000)
        assertTrue(model.uiState.value.hasFailed(SampleHouse.SILENT_LAMP))
        assertEquals(HouseValue.Level(50), model.uiState.value.shown(SampleHouse.SILENT_LAMP))
    }

    @Test
    fun theConnection_canBeLostAndComesBackAfterRetry() = runTest(dispatcher) {
        val house = house()
        house.reconnect()
        assertTrue(house.state.value is HouseState.Live)

        house.set(SampleHouse.LATE_LAMP, HouseValue.Level(90))
        house.set(SampleHouse.CONNECTION, HouseValue.Choice(SampleHouse.LOST))
        pass(SampleHouse.REPORT_MS + 1)
        assertEquals(HouseState.Unreachable(lastUpdateMs = 5L), house.state.value)
        assertTrue(runCatching { house.set("quick-lamp", HouseValue.Level(1)) }.isFailure)

        // A report from before does not bring the connection back.
        pass(SampleHouse.LATE_REPORT_MS)
        assertTrue(house.state.value is HouseState.Unreachable)

        house.reconnect()
        house.reconnect()
        assertEquals(HouseState.Connecting, house.state.value)
        pass(SampleHouse.CONNECT_MS + 1)
        assertEquals(HouseValue.Level(90), house.tile(SampleHouse.LATE_LAMP).value)
        assertEquals(HouseValue.Level(60), house.tile("quick-lamp").value)
        assertEquals(HouseValue.Choice("normal"), house.tile(SampleHouse.CONNECTION).value)
    }
}
