package com.onyxlens.helix.house

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val WAIT = HouseCommands.REPORT_WAIT_MS

/** What stays and what goes when the user turns away, when a lamp is gone for a while and when the house is. */
@OptIn(ExperimentalCoroutinesApi::class)
class HouseAwayTest {

    @get:Rule
    val main = MainRule()

    private class Setup {
        val signedIn = MutableStateFlow(true)
        val house = FakeHouse(
            listOf(
                HouseRoom(
                    "studio",
                    "Studio",
                    listOf(
                        lamp("ceiling", 80),
                        lamp("shelf", 40),
                        HouseTile.Door("gate", "Gate", DoorKind.DOOR, shut = true),
                        HouseTile.Page("oven", "Oven"),
                    ),
                ),
                HouseRoom("entry", "Entry", listOf(lamp("porch", 60))),
            ),
        )
        val model = HouseViewModel(house, signedIn, FakeRoomStore())
        val state get() = model.uiState.value
    }

    private class Way(val name: String, val leave: Setup.() -> Unit, val comeBack: Setup.() -> Unit)

    private class Step(val name: String, val act: Setup.() -> Unit)

    private val ways = listOf(
        Way("to another room", { model.selectRoom("entry") }, { model.selectRoom("studio") }),
        Way("to the list", { model.setRoomOpen(false) }, { model.setRoomOpen(true) }),
        Way("out of the window", { model.leaveRoom() }, { }),
    )

    /** Runs [test] on a new house for every way to leave and come back. */
    private fun everyWay(test: Setup.(way: String, leave: () -> Unit, comeBack: () -> Unit) -> Unit) =
        ways.forEach { way ->
            val setup = Setup()
            setup.test(way.name, { way.leave(setup) }, { way.comeBack(setup) })
        }

    @Test
    fun onlyTheQuestionAndThePage_goAway() = runTest(main.dispatcher) {
        everyWay { way, leave, comeBack ->
            model.commands.pressDoor("gate")
            leave()
            comeBack()
            assertNull(way, state.askingId)
            model.openPage("oven")
            leave()
            comeBack()
            assertNull(way, state.page)
            assertTrue(way, house.sent.isEmpty())
        }
    }

    @Test
    fun aCommandInFlight_isStillThere_withTheOnesBeforeIt() = runTest(main.dispatcher) {
        everyWay { way, leave, comeBack ->
            model.lights.set("ceiling", 30)
            leave()
            comeBack()
            assertEquals(way, 30, model.level("ceiling"))
            model.lights.set("ceiling", 60)
            leave()
            house.reports("ceiling", 30)
            comeBack()
            assertEquals(way, 60, model.level("ceiling"))
            assertEquals(way, setOf("ceiling"), state.going)
            pass(WAIT + 1)
            assertEquals(way, 30, model.level("ceiling"))
            assertEquals(way, setOf("ceiling"), state.failed)
        }
    }

    @Test
    fun aCommandThatIsStillOnItsWayOut_goesOut() = runTest(main.dispatcher) {
        everyWay { way, leave, _ ->
            house.gate = CompletableDeferred()
            model.lights.set("ceiling", 0)
            leave()
            house.gate?.complete(Unit)
            assertEquals(way, listOf("ceiling" to HouseValue.Level(0)), house.sent)
        }
    }

    @Test
    fun aFailureWhileAway_waitsOnItsOwnTile_untilItIsDealtWith() = runTest(main.dispatcher) {
        val ends = listOf(
            Step("retry") { model.commands.retry("ceiling") },
            Step("a new value") { model.lights.set("ceiling", 50) },
            Step("the value it has") { model.lights.set("ceiling", 80) },
            Step("the target after all") { house.reports("ceiling", 30) },
        )
        ends.forEach { end ->
            everyWay { way, leave, comeBack ->
                model.lights.set("ceiling", 30)
                leave()
                pass(WAIT + 1)
                assertEquals(way, setOf("ceiling"), state.failed)
                comeBack()
                leave()
                house.reports("porch", 10)
                comeBack()
                assertEquals(way, setOf("ceiling"), state.failed)
                assertEquals(way, 80, model.level("ceiling"))
                end.act(this)
                assertTrue("$way, ${end.name}", state.failed.isEmpty())
            }
        }
    }

    @Test
    fun aFailure_staysWhenTheLampIsSetElsewhere() = runTest(main.dispatcher) {
        with(Setup()) {
            model.lights.set("ceiling", 30)
            pass(WAIT + 1)
            house.reports("ceiling", 55)
            assertEquals(setOf("ceiling"), state.failed)
            assertEquals(55, model.level("ceiling"))
            model.commands.retry("ceiling")
            assertEquals(30, model.level("ceiling"))
        }
    }

    @Test
    fun aGateThatOpens_canBeShutAfterComingBack() = runTest(main.dispatcher) {
        everyWay { way, leave, comeBack ->
            model.commands.pressDoor("gate")
            model.commands.openAskedDoor()
            leave()
            comeBack()
            assertEquals(way, HouseValue.Shut(false), state.shown("gate"))
            model.commands.pressDoor("gate")
            assertNull(way, state.askingId)
            assertEquals(way, "gate" to HouseValue.Shut(true), house.sent.last())
        }
    }

    @Test
    fun theOldValueAfterAFailure_goesOutToo_becauseTheOtherMayStillArrive() = runTest(main.dispatcher) {
        with(Setup()) {
            model.lights.set("ceiling", 30)
            pass(WAIT + 1)
            model.lights.set("ceiling", 80)
            assertEquals("ceiling" to HouseValue.Level(80), house.sent.last())
            house.reports("ceiling", 30)
            assertEquals(80, model.level("ceiling"))
        }
    }

    @Test
    fun aLateReport_countsAsLateForAMinute() = runTest(main.dispatcher) {
        val late = HouseCommands.LATE_REPORT_MS
        for ((wait, shown) in listOf(late - 1_000 to 60, late + 1 to 30)) {
            with(Setup()) {
                model.lights.set("ceiling", 30)
                pass(wait)
                model.lights.set("ceiling", 60)
                house.reports("ceiling", 30)
                assertEquals("after $wait ms", shown, model.level("ceiling"))
            }
        }
    }

    @Test
    fun aLampThatStopsAnswering_keepsItsCommand_andTellsWhenItIsBack() = runTest(main.dispatcher) {
        with(Setup()) {
            model.lights.set("ceiling", 30)
            house.answers("ceiling", false)
            assertNull(state.shown("ceiling"))
            model.lights.set("ceiling", 10)
            model.commands.retry("ceiling")
            assertEquals("nothing is sent to it", 1, house.sent.size)
            pass(WAIT + 1)
            assertTrue(state.failed.isEmpty())
            house.answers("ceiling", true)
            assertEquals(setOf("ceiling"), state.failed)
            assertEquals(80, model.level("ceiling"))
        }
    }

    @Test
    fun aHouseThatIsGone_orAUserThatIs_endsEverything() = runTest(main.dispatcher) {
        val gone = listOf(
            Way("unreachable", { house.state.value = HouseState.Unreachable() }, { }),
            Way("signed out", { signedIn.value = false }, { signedIn.value = true }),
        )
        gone.forEach { way ->
            val how = way.name
            with(Setup()) {
                val before = house.state.value
                model.lights.setAll("studio", 5)
                pass(WAIT + 1)
                house.gate = CompletableDeferred()
                model.lights.set("porch", 0)
                model.commands.pressDoor("gate")
                val sent = house.sent.size
                way.leave(this)
                assertTrue(how, state.things.isEmpty() && state.balances.isEmpty())
                way.comeBack(this)
                house.state.value = before
                house.gate?.complete(Unit)
                pass(HouseCommands.LATE_REPORT_MS + 1)
                assertEquals(how, sent, house.sent.size)
                assertTrue(how, state.failed.isEmpty() && state.going.isEmpty())
                assertNull(how, state.askingId)
                assertEquals(how, listOf(80, 40, 60), listOf("ceiling", "shelf", "porch").map(model::level))
            }
        }
    }

    // The question about a door.

    /** The gate is open, was told to shut and shows that. Then somebody wants it open again. */
    private fun askedWhileShutting() = Setup().apply {
        house.reportsDoor("gate", shut = false)
        model.commands.pressDoor("gate")
        model.commands.pressDoor("gate")
        assertEquals("gate", state.askingId)
        assertEquals(listOf("gate" to HouseValue.Shut(true)), house.sent)
    }

    @Test
    fun theQuestion_staysWhileTheDoorShowsShut_andOpensItOnce() = runTest(main.dispatcher) {
        with(askedWhileShutting()) {
            repeat(3) { house.reports("porch", it) }
            assertEquals("gate", state.askingId)
            house.reportsDoor("gate", shut = true)
            assertEquals("gate", state.askingId)
            model.commands.openAskedDoor()
            assertEquals("gate" to HouseValue.Shut(false), house.sent.last())
            assertNull(state.askingId)
        }
    }

    @Test
    fun theQuestion_canBeAnsweredBeforeTheDoorIsShut() = runTest(main.dispatcher) {
        with(askedWhileShutting()) {
            model.commands.openAskedDoor()
            assertEquals(listOf(true, false).map { "gate" to HouseValue.Shut(it) }, house.sent)
            // The door does the one after the other.
            house.reportsDoor("gate", shut = true)
            assertEquals(HouseValue.Shut(false), state.shown("gate"))
            house.reportsDoor("gate", shut = false)
            assertTrue(state.going.isEmpty() && state.failed.isEmpty())
        }
    }

    @Test
    fun theQuestion_goesWithTheDoor_orWhenItIsOpenAfterAll() = runTest(main.dispatcher) {
        with(askedWhileShutting()) {
            pass(WAIT + 1)
            assertNull("it did not shut", state.askingId)
            assertEquals(setOf("gate"), state.failed)
        }
        with(askedWhileShutting()) {
            house.reportsRooms { room -> room.copy(tiles = room.tiles.filterNot { it.id == "gate" }) }
            assertNull("the house has no such door", state.askingId)
            model.commands.openAskedDoor()
            assertEquals(1, house.sent.size)
        }
    }
}
