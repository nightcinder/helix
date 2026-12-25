package com.onyxlens.helix.house

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every event against every state of one lamp, and the orders of events that go wrong most easily. */
class HouseThingTest {

    /** What the tile shows, where it is going, and the target it did not reach. */
    private data class Look(val shown: Int?, val going: Int? = null, val failed: Int? = null)

    private fun level(percent: Int) = HouseValue.Level(percent)

    private fun HouseThing.look(): Look {
        fun percent(value: HouseValue?) = (value as HouseValue.Level?)?.percent
        return Look(percent(shown), percent(going?.target.takeIf { answers }), percent(failure))
    }

    private fun HouseThing.ask(percent: Int, attempt: Long) = asked(HouseCommand(level(percent), attempt))
    private fun HouseThing.hear(percent: Int) = heard(level(percent))

    private val idle = HouseThing(level(80))
    private val waiting = idle.ask(30, 1)
    private val waitingAgain = waiting.ask(60, 2)
    private val failed = waitingAgain.unanswered(2)

    private val states = listOf(idle, waiting, waitingAgain, failed)
    private val looks = listOf(Look(80), Look(30, going = 30), Look(60, going = 60), Look(80, failed = 60))

    private fun check(event: String, expected: List<Look>, change: (HouseThing) -> HouseThing) =
        states.zip(expected).forEachIndexed { index, (state, wanted) ->
            assertEquals("$event in state $index", wanted, change(state).look())
        }

    @Test
    fun theStates_lookAsTheyShould() = check("nothing", looks) { it }

    @Test
    fun aCommand_showsItsTarget_andEndsTheNote() {
        check("60", List(4) { Look(60, going = 60) }) { it.ask(60, 9) }
        check("the reported value", List(4) { Look(80, going = 80) }) { it.ask(80, 9) }
    }

    @Test
    fun aReport_settlesOnlyWhatItIsAbout() {
        check("the newest target", List(4) { Look(60) }) { it.hear(60) }
        check(
            "an older target",
            listOf(Look(30), Look(30), Look(60, going = 60), Look(30, failed = 60)),
        ) { it.hear(30) }
        check("another value", listOf(Look(45), Look(45), Look(45), Look(45, failed = 60))) { it.hear(45) }
        check("nothing new", looks) { it.hear(80) }
        assertEquals("the tick moves", level(30), waitingAgain.hear(30).reported)
    }

    @Test
    fun timeOrRefusal_countsOnlyForTheNewestCommand() {
        check("the first", listOf(Look(80), Look(80, failed = 30), looks[2], looks[3])) { it.unanswered(1) }
        check("the second", listOf(Look(80), looks[1], Look(80, failed = 60), looks[3])) { it.unanswered(2) }
        check("forgotten", looks) { it.forgotten(1) }
    }

    @Test
    fun aLampThatStopsAnswering_showsNothing_andForgetsNothing() {
        check("silent", List(4) { Look(null) }) { it.silent() }
        check("back as it was", looks) { it.silent().hear(80) }
        check("back at another value", listOf(Look(45), Look(45), Look(45), Look(45, failed = 60))) {
            it.silent().hear(45)
        }
        assertEquals(Look(80, failed = 60), waitingAgain.silent().unanswered(2).hear(80).look())
    }

    @Test
    fun aLateReport_neverSettlesANewerCommand_howeverTheOlderOneEnded() {
        val ended = mapOf(
            "replaced" to waiting,
            "timed out" to waiting.unanswered(1),
            "answered with another value" to waiting.hear(35),
            "overtaken by the next one" to waiting.ask(60, 2).hear(60),
        )
        ended.forEach { (how, thing) ->
            val late = thing.ask(90, 5).hear(30)
            assertEquals(how, Look(90, going = 90), late.look())
            assertEquals(how, Look(30, failed = 90), late.unanswered(5).look())
        }
    }

    @Test
    fun theSameTargetTwice_canBeReportedTwice() {
        val thing = idle.ask(30, 1).ask(60, 2).ask(30, 3).ask(90, 4)
        assertEquals(Look(90, going = 90), thing.hear(30).hear(60).hear(30).look())
    }

    @Test
    fun longAfterACommand_aReportOfItsTargetIsNoLongerAboutIt() {
        val thing = waiting.unanswered(1).forgotten(1)
        assertTrue(thing.setElsewhere(level(30)))
        assertEquals(Look(30), thing.ask(60, 2).hear(30).look())
    }

    @Test
    fun aFailedWayBack_isToldWhenTheOlderCommandArrivesAfterAll() {
        val back = idle.ask(30, 1).ask(80, 2).unanswered(2)
        assertEquals("it is where it should be", Look(80), back.look())
        assertEquals(Look(30, failed = 80), back.hear(30).look())
        assertEquals(Look(80), back.hear(30).hear(80).look())
        assertEquals("set by somebody else", Look(45), back.hear(45).look())
    }

    @Test
    fun onlyAValueThatNobodyAskedFor_isSetElsewhere() {
        assertTrue(idle.setElsewhere(level(45)))
        assertTrue(failed.setElsewhere(level(45)))
        assertFalse("the same", idle.setElsewhere(level(80)))
        assertFalse("no word", idle.setElsewhere(null))
        assertFalse("late", failed.setElsewhere(level(30)))
        assertFalse("late", failed.setElsewhere(level(60)))
        assertFalse("an answer", waiting.setElsewhere(level(35)))
    }
}
