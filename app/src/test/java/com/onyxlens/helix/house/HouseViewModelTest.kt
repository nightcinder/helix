package com.onyxlens.helix.house

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val WAIT = HouseCommands.REPORT_WAIT_MS

/** What a tile shows between a command and the word of the house about it. */
@OptIn(ExperimentalCoroutinesApi::class)
class HouseViewModelTest {

    @get:Rule
    val main = MainRule()

    private val dispatcher = main.dispatcher
    private val signedIn = MutableStateFlow(true)
    private val store = FakeRoomStore()
    private val house = FakeHouse(
        listOf(
            HouseRoom("studio", "Studio", listOf(lamp("ceiling", 80), lamp("shelf", 40), lamp("corner", 0))),
            HouseRoom(
                "entry",
                "Entry",
                listOf(
                    lamp("porch", 60),
                    HouseTile.Door("gate", "Gate", DoorKind.DOOR, shut = true),
                    HouseTile.Stepper("heat", "Heating", 20, 15..21),
                ),
            ),
        ),
    )

    private fun model() = HouseViewModel(house, signedIn, store)

    @Test
    fun theTargetShowsAtOnce_withTheOldLevelBesideIt_untilTheHouseReports() = runTest(dispatcher) {
        val model = model()
        model.lights.set("ceiling", 30)
        assertEquals(listOf("ceiling" to HouseValue.Level(30)), house.sent)
        assertEquals(30, model.level("ceiling"))
        assertEquals(HouseValue.Level(80), model.uiState.value.things.getValue("ceiling").reported)

        house.reports("ceiling", 30)
        assertTrue(model.uiState.value.going.isEmpty())
        pass(WAIT + 1)
        assertTrue(model.uiState.value.failed.isEmpty())
    }

    @Test
    fun withoutAReport_theRealLevelComesBack_andRetryAsksAgain() = runTest(dispatcher) {
        val model = model()
        model.lights.set("ceiling", 30)
        pass(WAIT - 1)
        assertEquals(30, model.level("ceiling"))
        pass(2)
        assertEquals(80, model.level("ceiling"))
        assertTrue("ceiling" in model.uiState.value.failed)

        model.commands.retry("ceiling")
        assertEquals(2, house.sent.size)
        assertEquals(30, model.level("ceiling"))
        assertTrue(model.uiState.value.failed.isEmpty())
    }

    @Test
    fun aLateReport_takesTheNoteAway() = runTest(dispatcher) {
        val model = model()
        model.lights.set("ceiling", 30)
        pass(WAIT + 2_000)
        assertTrue("ceiling" in model.uiState.value.failed)
        house.reports("ceiling", 30)
        assertTrue(model.uiState.value.failed.isEmpty())
        assertEquals(30, model.level("ceiling"))
    }

    @Test
    fun anotherValueThanAskedFor_isWhatShows() = runTest(dispatcher) {
        val model = model()
        model.lights.set("ceiling", 30)
        house.reports("ceiling", 35)
        assertEquals(35, model.level("ceiling"))
        pass(WAIT + 1)
        assertTrue(model.uiState.value.failed.isEmpty())
    }

    @Test
    fun theNewestCommandDecides_andTheReportOfTheOneBeforeDoesNotEndIt() = runTest(dispatcher) {
        val model = model()
        model.lights.set("ceiling", 30)
        pass(WAIT - 1_000)
        model.lights.set("ceiling", 60)
        house.reports("ceiling", 30)
        assertEquals(60, model.level("ceiling"))
        // The time of the first command is up, but it no longer counts.
        pass(2_000)
        assertEquals(60, model.level("ceiling"))
        pass(WAIT)
        assertEquals(30, model.level("ceiling"))
        assertEquals(HouseValue.Level(60), model.uiState.value.things.getValue("ceiling").failure)
    }

    @Test
    fun aLateReportOfACommandThatTimedOut_doesNotEndTheNextOne() = runTest(dispatcher) {
        val model = model()
        model.lights.set("ceiling", 30)
        pass(WAIT + 1)
        model.lights.set("ceiling", 60)
        house.reports("ceiling", 30)
        assertEquals(60, model.level("ceiling"))
        house.reports("ceiling", 60)
        assertTrue(model.uiState.value.going.isEmpty())
    }

    @Test
    fun backToTheOldLevel_isSentToo_andWaitsForTheHouse() = runTest(dispatcher) {
        val model = model()
        model.lights.set("ceiling", 30)
        model.lights.set("ceiling", 80)
        assertEquals(2, house.sent.size)
        house.reports("ceiling", 30)
        assertEquals(80, model.level("ceiling"))
        house.reports("ceiling", 80)
        pass(WAIT + 1)
        assertEquals(80, model.level("ceiling"))
        assertTrue(model.uiState.value.failed.isEmpty())
    }

    @Test
    fun aCommandThatIsStillOnItsWayOut_isReplacedByTheNextOne() = runTest(dispatcher) {
        val model = model()
        house.gate = CompletableDeferred()
        model.lights.set("ceiling", 30)
        model.lights.set("ceiling", 60)
        house.gate?.complete(Unit)
        runCurrent()
        assertEquals(listOf("ceiling" to HouseValue.Level(60)), house.sent)
    }

    @Test
    fun aCommandThatIsRefused_isToldAtOnce() = runTest(dispatcher) {
        val model = model()
        house.refuses = true
        model.lights.set("ceiling", 30)
        assertEquals(80, model.level("ceiling"))
        assertTrue("ceiling" in model.uiState.value.failed)
    }

    @Test
    fun aHouseThatGivesUpByItself_isToldToo() = runTest(dispatcher) {
        val model = model()
        house.ownLimitMs = 1_000
        model.lights.set("ceiling", 30)
        pass(1_001)
        assertEquals(80, model.level("ceiling"))
        assertTrue("ceiling" in model.uiState.value.failed)
    }

    @Test
    fun theSameCommandTwice_goesOutOnce() = runTest(dispatcher) {
        val model = model()
        model.lights.set("ceiling", 30)
        model.lights.set("ceiling", 30)
        model.lights.set("shelf", 40)
        assertEquals(1, house.sent.size)
    }

    @Test
    fun allLights_keepTheirBalance_andTheOneThatDoesNotFollowSaysSo() = runTest(dispatcher) {
        val model = model()
        model.lights.setAll("studio", 40)
        assertEquals(
            listOf("ceiling" to HouseValue.Level(40), "shelf" to HouseValue.Level(20)),
            house.sent,
        )
        house.reports("ceiling", 40)
        pass(WAIT + 1)
        assertEquals(40, model.level("ceiling"))
        assertEquals(40, model.level("shelf"))
        assertEquals(setOf("shelf"), model.uiState.value.failed)
    }

    @Test
    fun allLightsOffAndOn_bringsBackTheLevelsFromBefore() = runTest(dispatcher) {
        val model = model()
        model.lights.toggleAll("studio")
        house.reports("ceiling", 0)
        house.reports("shelf", 0)
        house.sent.clear()
        model.lights.toggleAll("studio")
        assertEquals(80, model.level("ceiling"))
        assertEquals(40, model.level("shelf"))
        // It was never on, so there is no level to go back to.
        assertEquals(50, model.level("corner"))
    }

    @Test
    fun turnAllOff_reachesEveryRoom_andOnlyWhatIsOn() = runTest(dispatcher) {
        model().lights.turnAllOff()
        assertEquals(listOf("ceiling", "shelf", "porch"), house.sent.map { it.first })
    }

    @Test
    fun aHouseThatIsGone_takesTheQuestionAndTheCommandWithIt() = runTest(dispatcher) {
        val rooms = (house.state.value as HouseState.Live).rooms
        val model = model()
        house.gate = CompletableDeferred()
        model.lights.set("ceiling", 30)
        model.commands.pressDoor("gate")
        assertEquals("gate", model.uiState.value.askingId)

        house.state.value = HouseState.Unreachable(lastUpdateMs = 7L)
        assertEquals(HouseLink.UNREACHABLE, model.uiState.value.link)
        assertTrue(model.uiState.value.rooms.isEmpty())
        model.commands.openAskedDoor()
        model.lights.set("ceiling", 10)

        house.state.value = HouseState.Live(rooms)
        house.gate?.complete(Unit)
        pass(WAIT + 1)
        assertTrue(house.sent.isEmpty())
        assertEquals(80, model.level("ceiling"))
        assertNull(model.uiState.value.askingId)
        assertTrue(model.uiState.value.failed.isEmpty())
    }

    @Test
    fun signingOut_endsEverything_andSigningInStartsClean() = runTest(dispatcher) {
        val model = model()
        house.gate = CompletableDeferred()
        model.lights.set("ceiling", 30)
        model.commands.pressDoor("gate")
        signedIn.value = false
        assertTrue(model.uiState.value.rooms.isEmpty())
        model.lights.set("ceiling", 10)

        signedIn.value = true
        house.gate?.complete(Unit)
        pass(WAIT + 1)
        assertTrue(house.sent.isEmpty())
        assertEquals(80, model.level("ceiling"))
        assertNull(model.uiState.value.askingId)
    }

    @Test
    fun openingAsksOnce_andShuttingDoesNotAsk() = runTest(dispatcher) {
        val model = model()
        model.commands.pressDoor("gate")
        assertTrue(house.sent.isEmpty())
        model.commands.openAskedDoor()
        assertEquals(listOf("gate" to HouseValue.Shut(false)), house.sent)
        assertNull(model.uiState.value.askingId)
        // A second press on the same button is not a second command.
        model.commands.openAskedDoor()
        assertEquals(1, house.sent.size)

        house.reportsDoor("gate", shut = false)
        model.commands.pressDoor("gate")
        assertEquals("gate" to HouseValue.Shut(true), house.sent.last())
    }

    @Test
    fun retry_asksBeforeItOpensADoor_andCancelSendsNothing() = runTest(dispatcher) {
        val model = model()
        model.commands.pressDoor("gate")
        model.commands.openAskedDoor()
        pass(HouseCommands.REPORT_WAIT_MS)
        model.commands.retry("gate")
        assertEquals("gate", model.uiState.value.askingId)
        assertEquals(1, house.sent.size)
        model.commands.dismissQuestion()
        assertEquals("the note is still there", setOf("gate"), model.uiState.value.failed)
        model.commands.retry("gate")
        model.commands.openAskedDoor()
        assertEquals(List(2) { "gate" to HouseValue.Shut(false) }, house.sent)

        // Shutting is safe, so there Retry does it at once.
        house.reportsDoor("gate", shut = false)
        model.commands.pressDoor("gate")
        pass(HouseCommands.REPORT_WAIT_MS)
        model.commands.retry("gate")
        assertNull(model.uiState.value.askingId)
        assertEquals(List(2) { "gate" to HouseValue.Shut(true) }, house.sent.takeLast(2))
    }

    @Test
    fun theQuestion_goesWhenTheDoorOpensByItself() = runTest(dispatcher) {
        val model = model()
        model.commands.pressDoor("gate")
        house.reportsDoor("gate", shut = false)
        assertNull(model.uiState.value.askingId)
        model.commands.openAskedDoor()
        assertTrue(house.sent.isEmpty())
    }

    @Test
    fun aStepper_countsFromWhereItIsGoing_andStopsAtItsEnd() = runTest(dispatcher) {
        val model = model()
        repeat(3) { model.commands.step("heat", up = true) }
        assertEquals(listOf("heat" to HouseValue.Number(21)), house.sent)
        repeat(2) { model.commands.step("heat", up = false) }
        assertEquals(HouseValue.Number(19), model.uiState.value.shown("heat"))
    }

    @Test
    fun theLastRoom_isRemembered() = runTest(dispatcher) {
        model().selectRoom("entry")
        assertEquals("entry", store.roomId)
        assertEquals("entry", model().uiState.value.room?.id)
        // A room that is no longer there is not a dead end.
        store.roomId = "attic"
        assertEquals("studio", model().uiState.value.room?.id)
    }

    @Test
    fun reconnect_onlyAsksWhileTheHouseIsGone() = runTest(dispatcher) {
        val model = model()
        model.reconnect()
        assertEquals(0, house.reconnects)
        house.state.value = HouseState.Unreachable()
        model.reconnect()
        assertEquals(1, house.reconnects)
        assertFalse(model.uiState.value.link == HouseLink.LIVE)
    }

    @Test
    fun dispatchPageCommand_reportsFailureAndClearsOnDismissOrClose() = runTest(dispatcher) {
        val sent = mutableListOf<Pair<String, String>>()
        var fail = true
        val pageSource = object : HouseSource, HousePageSource {
            override val state = kotlinx.coroutines.flow.MutableStateFlow<HouseState>(
                HouseState.Live(emptyList()),
            )
            override val pageVariables = kotlinx.coroutines.flow.emptyFlow<HousePageVariable>()
            override suspend fun set(id: String, value: HouseValue) = Unit
            override fun reconnect() = Unit
            override suspend fun loadPage(id: String) = HousePageDocument(id, "", emptyMap())
            override suspend fun sendPageCommand(id: String, command: String) {
                sent += id to command
                if (fail) throw java.io.IOException("Bridge refused")
            }
        }
        val model = HouseViewModel(pageSource, kotlinx.coroutines.flow.MutableStateFlow(true), store)
        model.openPage("vac")
        model.dispatchPageCommand("vac", "UI_START")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("vac" to "UI_START"), sent)
        assertEquals("Bridge refused", model.pageCommandErrors.value["vac"])
        model.clearPageCommandError("vac")
        assertNull(model.pageCommandErrors.value["vac"])

        model.dispatchPageCommand("vac", "UI_STOP")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("Bridge refused", model.pageCommandErrors.value["vac"])
        model.closePage()
        assertNull(model.pageCommandErrors.value["vac"])

        fail = false
        model.dispatchPageCommand("vac", "UI_DOCK")
        dispatcher.scheduler.advanceUntilIdle()
        assertNull(model.pageCommandErrors.value["vac"])
    }

    @Test
    fun drop_cancelsInFlightPageCommand_whileClosePageLetsItContinue() = runTest(dispatcher) {
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var cancelled = false
        val sent = mutableListOf<Pair<String, String>>()
        val stateFlow = kotlinx.coroutines.flow.MutableStateFlow<HouseState>(HouseState.Live(emptyList()))
        val pageSource = object : HouseSource, HousePageSource {
            override val state = stateFlow
            override val pageVariables = kotlinx.coroutines.flow.emptyFlow<HousePageVariable>()
            override suspend fun set(id: String, value: HouseValue) = Unit
            override fun reconnect() = Unit
            override suspend fun loadPage(id: String) = HousePageDocument(id, "", emptyMap())
            override suspend fun sendPageCommand(id: String, command: String) {
                sent += id to command
                started.complete(Unit)
                try {
                    gate.await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    cancelled = true
                    throw e
                }
                throw java.io.IOException("Late failure")
            }
        }
        val model = HouseViewModel(pageSource, kotlinx.coroutines.flow.MutableStateFlow(true), store)
        model.openPage("vac")
        model.dispatchPageCommand("vac", "UI_START")
        dispatcher.scheduler.runCurrent()
        assertTrue(started.isCompleted)

        // Pressing Back / closePage lets the in-flight command continue.
        model.closePage()
        assertFalse(cancelled)

        // House drop (Unreachable) cancels it and prevents late errors from entering the map.
        stateFlow.value = HouseState.Unreachable()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(cancelled)
        assertTrue(model.pageCommandErrors.value.isEmpty())
    }

    @Test
    fun dispatchPageCommand_serializesPerPageInOrder_andDropCancelsQueued() = runTest(dispatcher) {
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
        val started = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val stateFlow = MutableStateFlow<HouseState>(HouseState.Live(emptyList()))
        val pageSource = object : HouseSource, HousePageSource {
            override val state = stateFlow
            override val pageVariables = kotlinx.coroutines.flow.emptyFlow<HousePageVariable>()
            override suspend fun set(id: String, value: HouseValue) = Unit
            override fun reconnect() = Unit
            override suspend fun loadPage(id: String) = HousePageDocument(id, "", emptyMap())
            override suspend fun sendPageCommand(id: String, command: String) {
                started += command
                try {
                    gates[command]?.await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    cancelled += command
                    throw e
                }
            }
        }
        val model = HouseViewModel(pageSource, MutableStateFlow(true), store)
        val pickGate = CompletableDeferred<Unit>()
        gates["UI_PICK"] = pickGate

        model.dispatchPageCommand("vac", "UI_PICK")
        model.dispatchPageCommand("vac", "UI_START")
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf("UI_PICK"), started)

        pickGate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("UI_PICK", "UI_START"), started)

        val gateA = CompletableDeferred<Unit>()
        gates["UI_A"] = gateA
        model.dispatchPageCommand("vac", "UI_A")
        model.dispatchPageCommand("vac", "UI_B")
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf("UI_PICK", "UI_START", "UI_A"), started)

        stateFlow.value = HouseState.Unreachable()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("UI_A"), cancelled)
        assertEquals(listOf("UI_PICK", "UI_START", "UI_A"), started)
    }

    @Test
    fun dispatchPageCommand_dropsQueuedCommandsAfterFailure_butAllowsLaterCommands() = runTest(dispatcher) {
        val pickGate = CompletableDeferred<Unit>()
        val started = mutableListOf<String>()
        val pageSource = object : HouseSource, HousePageSource {
            override val state = MutableStateFlow<HouseState>(HouseState.Live(emptyList()))
            override val pageVariables = kotlinx.coroutines.flow.emptyFlow<HousePageVariable>()
            override suspend fun set(id: String, value: HouseValue) = Unit
            override fun reconnect() = Unit
            override suspend fun loadPage(id: String) = HousePageDocument(id, "", emptyMap())
            override suspend fun sendPageCommand(id: String, command: String) {
                started += command
                if (command == "UI_PICK") {
                    pickGate.await()
                    throw java.io.IOException("Timeout")
                }
            }
        }
        val model = HouseViewModel(pageSource, MutableStateFlow(true), store)
        model.dispatchPageCommand("vac", "UI_PICK")
        model.dispatchPageCommand("vac", "UI_START")
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf("UI_PICK"), started)

        pickGate.complete(Unit)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("UI_PICK"), started)
        assertEquals("Timeout", model.pageCommandErrors.value["vac"])

        // A command dispatched after the failure runs normally and clears the banner.
        model.dispatchPageCommand("vac", "UI_RETRY")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("UI_PICK", "UI_RETRY"), started)
        assertNull(model.pageCommandErrors.value["vac"])
    }
}
