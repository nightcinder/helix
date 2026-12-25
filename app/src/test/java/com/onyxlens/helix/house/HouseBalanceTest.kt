package com.onyxlens.helix.house

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The lamps of a room that are moved together. */
@OptIn(ExperimentalCoroutinesApi::class)
class HouseBalanceTest {

    @get:Rule
    val main = MainRule()

    private class Setup(vararg more: HouseTile) {
        val house = FakeHouse(
            listOf(
                HouseRoom("studio", "Studio", listOf(lamp("ceiling", 80), lamp("shelf", 40), *more)),
                HouseRoom("entry", "Entry", listOf(lamp("porch", 60))),
            ),
        )
        val model = HouseViewModel(house, flowOf(true), FakeRoomStore())
        val levels get() = listOf(model.level("ceiling"), model.level("shelf"))
        val bar get() = model.uiState.value.let { state -> checkNotNull(state.allLights(state.rooms.first())) }

        /** Moves the bar, and the house follows. */
        fun all(percent: Int) {
            model.lights.setAll("studio", percent)
            house.follows()
        }
    }

    private class Change(val name: String, val after: List<Int> = emptyList(), val act: Setup.() -> Unit)

    private val fan = lamp("fan", 100).copy(dimmable = false)

    @Test
    fun theBalance_survivesEveryLevel() = runTest(main.dispatcher) {
        for (low in 0..75 step 5) {
            with(Setup()) {
                all(low)
                all(80)
                assertEquals("through $low", listOf(80, 40), levels)
            }
        }
        with(Setup()) {
            listOf(50, 10, 5, 15, 5, 0, 5, 100).forEach { all(it) }
            assertEquals(listOf(100, 50), levels)
        }
    }

    @Test
    fun theBalance_survivesAHouseThatIsSlowerThanTheUser() = runTest(main.dispatcher) {
        with(Setup()) {
            model.lights.setAll("studio", 5)
            model.lights.setAll("studio", 80)
            assertEquals(listOf(80, 40), levels)
            house.follows()
            assertEquals(listOf(80, 40), levels)
            assertTrue(model.uiState.value.going.isEmpty())
        }
    }

    @Test
    fun theBalance_survivesALampThatDidNotFollow() = runTest(main.dispatcher) {
        with(Setup()) {
            model.lights.setAll("studio", 5)
            house.reports("ceiling", 5)
            pass(HouseCommands.REPORT_WAIT_MS + 1)
            assertEquals(listOf(5, 40), levels)
            model.commands.retry("shelf")
            house.reports("shelf", 5)
            all(80)
            assertEquals(listOf(80, 40), levels)
        }
    }

    @Test
    fun theBalance_survivesOffAndOn() = runTest(main.dispatcher) {
        val switches = listOf(
            Change("the bar") { model.lights.toggleAll("studio") },
            Change("the whole house") { model.lights.turnAllOff() },
        )
        switches.forEach { off ->
            val name = off.name
            with(Setup()) {
                all(5)
                off.act(this)
                house.follows()
                assertEquals(name, listOf(0, 0), levels)
                model.lights.toggleAll("studio")
                house.follows()
                assertEquals(name, listOf(5, 5), levels)
                all(80)
                assertEquals(name, listOf(80, 40), levels)
            }
        }
    }

    /** After the bar was at 5, both lamps are at 5. Each of these makes what is there now the new balance. */
    @Test
    fun theBalance_isNew_afterAChangeThatWasNotTheBars() = runTest(main.dispatcher) {
        val changes = listOf(
            Change("one lamp is set", listOf(50, 100)) {
                model.lights.set("shelf", 10)
                house.follows()
            },
            Change("one lamp is set to what it is", listOf(100, 100)) { model.lights.set("shelf", 5) },
            Change("one lamp is turned off", listOf(100, 0)) {
                model.lights.toggle("shelf")
                house.follows()
            },
            Change("a report from outside", listOf(25, 100)) { house.reports("shelf", 20) },
            Change("outside, to the level it had", listOf(15, 100)) { house.reports("shelf", 40) },
            Change("a lamp comes", listOf(100, 100)) {
                house.reportsRooms { if (it.id == "studio") it.copy(tiles = it.tiles + lamp("new", 5)) else it }
            },
            Change("a lamp goes and comes back", listOf(100, 100)) {
                house.answers("shelf", false)
                house.answers("shelf", true)
            },
        )
        changes.forEach { change ->
            with(Setup()) {
                all(5)
                assertEquals(listOf(5, 5), levels)
                change.act(this)
                all(100)
                assertEquals(change.name, change.after, levels)
            }
        }
    }

    @Test
    fun whatHappensInAnotherRoom_leavesTheBalance() = runTest(main.dispatcher) {
        with(Setup()) {
            all(5)
            house.reports("porch", 10)
            model.lights.set("porch", 70)
            house.follows()
            all(80)
            assertEquals(listOf(80, 40), levels)
        }
    }

    @Test
    fun aLampThatWasOff_joinsWhenItIsTurnedOnWithTheOthers() = runTest(main.dispatcher) {
        with(Setup(lamp("corner", 0))) {
            all(40)
            assertEquals("it stays off", 0, model.level("corner"))
            repeat(2) {
                model.lights.toggleAll("studio")
                house.follows()
            }
            assertEquals(50, model.level("corner"))
            all(100)
            assertEquals("it does not go out", 100, model.level("corner"))
        }
    }

    /** Everything that moves the lamps together, in every order of up to four. None of it may cost the balance. */
    @Test
    fun theBalance_survivesEveryOrder_alsoWhenALampThatWasOffJoins() = runTest(main.dispatcher) {
        val moves = listOf(
            Change("5") { model.lights.setAll("studio", 5) },
            Change("0") { model.lights.setAll("studio", 0) },
            Change("100") { model.lights.setAll("studio", 100) },
            Change("switch") { model.lights.toggleAll("studio") },
            Change("whole house off") { model.lights.turnAllOff() },
        )
        var orders = listOf(emptyList<Change>())
        repeat(4) {
            orders = orders.flatMap { order -> moves.map { order + it } }
            for (order in orders) {
                val name = order.joinToString { it.name }
                with(Setup(lamp("corner", 0))) {
                    order.forEach {
                        it.act(this)
                        house.follows()
                    }
                    val joined = model.level("corner") > 0
                    all(80)
                    assertEquals(name, listOf(80, 40), levels)
                    assertTrue(name, model.level("corner") == 80 || !joined)
                }
            }
        }
    }

    @Test
    fun lampsThatWereAllOff_makeTheirBalanceWhenTheyComeOn() = runTest(main.dispatcher) {
        with(Setup()) {
            house.reports("ceiling", 0)
            house.reports("shelf", 0)
            model.lights.toggleAll("studio")
            house.follows()
            assertEquals(listOf(80, 40), levels)
            all(5)
            all(100)
            assertEquals(listOf(100, 50), levels)
        }
    }

    @Test
    fun allOffAndOn_reachesTheLampThatCannotDim_andNotTheOneThatDoesNotAnswer() = runTest(main.dispatcher) {
        with(Setup(fan, lamp("attic", 30).copy(answers = false))) {
            model.lights.toggleAll("studio")
            assertEquals(setOf("ceiling", "shelf", "fan"), house.sent.map { it.first }.toSet())
            house.follows()
            assertFalse(bar.on)
            model.lights.toggleAll("studio")
            assertEquals(setOf("ceiling", "shelf", "fan"), house.sent.map { it.first }.toSet())
            house.follows()
            assertEquals(100, model.level("fan"))
            assertEquals(listOf(80, 40), levels)
        }
    }

    @Test
    fun theBar_isOnAsLongAsOneLampIs() = runTest(main.dispatcher) {
        with(Setup(fan)) {
            house.reports("ceiling", 0)
            house.reports("shelf", 0)
            assertEquals(AllLights(percent = 0, tick = null, on = true), bar)
            // So the button turns off what is on, and does not turn on the rest.
            model.lights.toggleAll("studio")
            assertEquals(listOf("fan" to HouseValue.Level(0)), house.sent)
            pass(HouseCommands.REPORT_WAIT_MS + 1)
            assertTrue("it did not go off", bar.on)
        }
    }

    @Test
    fun theBar_dimsOnlyWhatCanDim_andAtZeroItTurnsOffTheRest() = runTest(main.dispatcher) {
        with(Setup(fan)) {
            all(20)
            assertEquals(100, model.level("fan"))
            all(0)
            assertEquals(0, model.level("fan"))
            all(80)
            assertEquals(listOf(80, 40), levels)
            assertEquals(0, model.level("fan"))
        }
    }

    @Test
    fun turnAllOff_alsoReachesALampThatReadsOff_butWasAskedToTurnOn() = runTest(main.dispatcher) {
        with(Setup(lamp("corner", 0))) {
            model.lights.set("corner", 50)
            pass(HouseCommands.REPORT_WAIT_MS + 1)
            assertEquals(0, model.level("corner"))
            house.sent.clear()
            model.lights.turnAllOff()
            assertTrue("corner" to HouseValue.Level(0) in house.sent)
        }
    }
}
