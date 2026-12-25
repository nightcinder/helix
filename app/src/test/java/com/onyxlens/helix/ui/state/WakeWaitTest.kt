package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.WakeFailure
import com.onyxlens.helix.core.stream.WakeRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The table of a wait for a PC: every event in every phase, once and twice. */
class WakeWaitTest {

    private val mine = 7L
    private val idle = StreamConnectionState()

    private fun session(status: StreamConnectionStatus, failure: StreamFailure? = null, start: Long = mine) =
        StreamConnectionState(status, failure = failure, session = StreamConfig(start = start))

    private fun failed(failure: StreamFailure) = session(StreamConnectionStatus.Error, failure)

    private val sending = WakeWait(TermixHost(id = 3, name = "desk", ip = "192.0.2.20"))
    private val waiting = sending.wakeAnswered(null)
    private val asked = waiting.pcAsked(answers = true, outOfReach = false, number = mine)
    private val starting = asked.startTaken(session(StreamConnectionStatus.Connecting))
    private val over = waiting.sessionIs(session(StreamConnectionStatus.Connected))

    private val states = listOf(sending, waiting, asked, starting, over)

    private fun WakeWait.seconds(count: Int, session: StreamConnectionState = idle) =
        (1..count).fold(this) { wait, _ -> wait.secondPassed(session) }

    private class Event(val name: String, val happens: (WakeWait) -> WakeWait)

    /** The phases after each event, in the order of [states]. "-" is: nothing changes. */
    private val table = mapOf(
        Event("the wake went out") { it.wakeAnswered(null) } to "WAITING - - - -",
        Event("the wake was refused") { it.wakeAnswered(WakeRefusal(WakeFailure.REFUSED)) } to "OVER - - - -",
        Event("the time is up") { it.seconds(WakeWait.WAIT_SECONDS) } to "- OVER ASKED STARTING -",
        Event("the PC takes streams") { it.pcAsked(true, false, mine) } to "- ASKED - - -",
        Event("the PC is silent") { it.pcAsked(false, false, mine) } to "- - - - -",
        Event("the PC is out of reach") { it.pcAsked(false, true, mine) } to "- - - - -",
        Event("the client took the start") { it.startTaken(session(StreamConnectionStatus.Connecting)) } to
            "- - STARTING - -",
        Event("the start streams") { it.sessionIs(session(StreamConnectionStatus.Connected)) } to "OVER OVER - OVER -",
        Event("the start shows a PIN") { it.sessionIs(session(StreamConnectionStatus.Pairing)) } to
            "OVER OVER - OVER -",
        Event("the PC is not ready") { it.sessionIs(failed(StreamFailure.NOT_READY)) } to "- - - WAITING -",
        Event("the PC runs another app") { it.sessionIs(failed(StreamFailure.REFUSED)) } to "- - - OVER -",
        Event("Tailscale wants a sign-in") { it.sessionIs(failed(StreamFailure.TAILSCALE_SIGN_IN)) } to "- - - OVER -",
        Event("another window starts") { it.sessionIs(session(StreamConnectionStatus.Connecting, start = 8)) } to
            "OVER OVER - OVER -",
        Event("another window's start fails") {
            it.sessionIs(session(StreamConnectionStatus.Error, StreamFailure.NOT_READY, start = 8))
        } to "- - - OVER -",
        Event("another window ends the start") { it.sessionIs(idle) } to "- - - OVER -",
    )

    @Test
    fun everyEventInEveryPhase() {
        for ((event, row) in table) {
            val expected = row.split(" ")
            states.forEachIndexed { index, before ->
                val name = "${event.name}, while ${before.phase}"
                val after = event.happens(before)
                val phase = expected[index].takeIf { it != "-" } ?: before.phase.name
                assertEquals(name, phase, after.phase.name)
                assertEquals("$name, twice", after, event.happens(after))
                if (before.phase == WakePhase.OVER) assertEquals("$name, late", before, after)
            }
        }
    }

    @Test
    fun onlyARefusalAndTheEndOfTheTime_leaveAMessage() {
        for ((event, _) in table) {
            for (before in states) {
                val failed = event.happens(before).failed ?: continue
                assertTrue(event.name, event.name in setOf("the wake was refused", "the time is up"))
                assertEquals(before.host, failed.host)
            }
        }
    }

    @Test
    fun whenTheTimeIsUp_theWordsFollowFromWhatWasSeen() {
        val seen = mapOf(
            false to WakeFailure.DID_NOT_WAKE,
            true to WakeFailure.NOT_STREAMING,
            null to WakeFailure.UNKNOWN,
        )
        for ((up, failure) in seen) {
            assertEquals(failure, waiting.termixSaid(up).seconds(WakeWait.WAIT_SECONDS).failed?.failure)
        }
        val noAnswer = failed(StreamFailure.NO_ANSWER)
        val tried = starting.sessionIs(noAnswer)
        assertNull("the error of the start says it", tried.seconds(WakeWait.WAIT_SECONDS, noAnswer).shown)
        assertEquals(
            "somebody put that error away",
            WakeFailure.DID_NOT_WAKE,
            tried.seconds(WakeWait.WAIT_SECONDS).failed?.failure,
        )
    }

    @Test
    fun startsAreCounted_andNoneFollowsWhenTheTimeIsUp() {
        val notReady = failed(StreamFailure.NOT_READY)
        var wait = waiting
        repeat(WakeWait.MAX_STARTS) {
            assertEquals("start ${it + 1}", WakePhase.WAITING, wait.phase)
            wait = wait.pcAsked(true, false, mine).startTaken(notReady)
        }
        assertEquals(WakePhase.OVER, wait.phase)

        val late = starting.seconds(WakeWait.WAIT_SECONDS)
        assertEquals("it may still work", WakePhase.STARTING, late.phase)
        assertEquals(WakePhase.OVER, late.sessionIs(notReady).phase)
    }

    /** No start can reach the PC from here, but the user only hears that once it is not the PC that is off. */
    @Test
    fun aPcOutOfReach_isStartedOnceTermixHasSaidForAWhileThatItIsOn() {
        fun asked(wait: WakeWait) = wait.pcAsked(answers = false, outOfReach = true, number = mine).phase
        val long = WakeWait.UP_FOR_LONG_SECONDS
        assertEquals(WakePhase.WAITING, asked(waiting.seconds(long)))
        val up = waiting.seconds(5).termixSaid(true)
        assertEquals(WakePhase.WAITING, asked(up.seconds(long - 1)))
        assertEquals(WakePhase.ASKED, asked(up.seconds(long - 1).termixSaid(true).termixSaid(null).seconds(1)))
        assertEquals("it went off again", WakePhase.WAITING, asked(up.seconds(long).termixSaid(false).termixSaid(true)))
    }

    /** Nobody can tell from here whether the PC woke. The start at the end says what is in the way. */
    @Test
    fun aPcOutOfReach_isStartedInTheLastSeconds_whateverTermixSays() {
        fun asked(wait: WakeWait) = wait.pcAsked(answers = false, outOfReach = true, number = mine).phase
        val early = WakeWait.WAIT_SECONDS - WakeWait.LAST_SECONDS - 1
        for (up in listOf(null, false)) {
            assertEquals("$up", WakePhase.WAITING, asked(waiting.termixSaid(up).seconds(early)))
            assertEquals("$up", WakePhase.ASKED, asked(waiting.termixSaid(up).seconds(early + 1)))
        }
        val inReach = waiting.seconds(early + 1).pcAsked(answers = false, outOfReach = false, number = mine)
        assertEquals("it is only silent", WakePhase.WAITING, inReach.phase)
    }

    @Test
    fun theScreenShowsTheWaitUntilItIsOver() {
        assertEquals(WakeState.Waiting(sending.host), sending.shown)
        assertEquals(WakeState.Waiting(sending.host, progress = 0.5f), waiting.seconds(WakeWait.WAIT_SECONDS / 2).shown)
        for (wait in listOf(asked, starting)) assertEquals(true, (wait.shown as WakeState.Waiting).starting)
        assertNull(over.shown)
    }
}
