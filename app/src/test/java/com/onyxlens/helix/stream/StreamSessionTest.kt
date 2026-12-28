package com.onyxlens.helix.stream

import com.onyxlens.helix.core.model.MAX_RECONNECTS
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamTransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The table of a stream session: every event in every state, once and twice. */
class StreamSessionTest {

    private val run = 1
    private val config = StreamConfig(hostIp = "192.0.2.20", start = 7)
    private val lost = StreamEnd(StreamFailure.LOST, "Connection lost (error -1)")
    private val silent = StreamEnd(StreamFailure.NO_ANSWER, "The PC did not answer.")

    private val idle = StreamSession()
    private val starting = StreamSession.starting(config).engineBegins(run)
    private val pairing = StreamSession.starting(config).pairingAsked("4821")
    private val running = starting.connected(epochMs = 5)
    private val dropped = running.failed(lost, canComeBack = true)
    private val trying = dropped.nextTry().tryBegins().engineBegins(run)
    private val broken = starting.failed(silent)

    private val states = listOf(idle, starting, pairing, running, dropped, trying, broken)

    /** The two halves of Reconnecting have names of their own, as nearly every event tells them apart. */
    private val StreamSession.name: String
        get() = when {
            isBetweenTries -> "Dropped"
            shown.status == StreamConnectionStatus.Reconnecting -> "Trying"
            shown.status == StreamConnectionStatus.Connecting -> "Starting"
            else -> shown.status.name
        }

    private class Event(val name: String, val happens: StreamSession.() -> StreamSession)

    /** What each event makes of [states], in their order. "-" is: nothing changes. */
    private val table = mapOf(
        Event("the PC wants a PIN") { pairingAsked("4821") } to "- Pairing - - - Dropped -",
        Event("the PIN was right") { paired() } to "- - Starting - - - -",
        Event("the pairing was cancelled") { pairingCancelled() } to "- - NotPaired - - - -",
        Event("the engine connects") { fromEngine(run) { connected(epochMs = 5) } } to "- Connected - - - Connected -",
        Event("the engine cannot start") { fromEngine(run) { failed(silent) } } to "- Error - Error - Dropped -",
        Event("the stream breaks off") { fromEngine(run) { failed(lost, canComeBack = true) } } to
            "- Error - Dropped - Dropped -",
        Event("the stream would break off again") { fromEngine(run) { failed(lost) } } to
            "- Error - Error - Dropped -",
        Event("the PC ends the stream") { fromEngine(run) { endedByHost() } } to
            "- Disconnected - Disconnected - Disconnected -",
        Event("an engine run from before reports") { fromEngine(run + 1) { failed(lost) } } to "- - - - - - -",
        Event("the PC refuses or is silent") { failed(silent) } to "- Error Error Error - Dropped -",
        Event("nothing runs on the PC any more") { endedByHost() } to
            "- Disconnected Disconnected Disconnected - Disconnected -",
        Event("the wait before a try is over") { tryBegins() } to "- - - - Trying - -",
        Event("a try takes too long") { if (name == "Trying") tryRanOut() else this } to "- - - - - Dropped -",
        Event("the stream ran well") { ranWell() } to "- - - Connected - - -",
        Event("the user ends it") { disconnected() } to List(7) { "Disconnected" }.joinToString(" "),
        Event("the pairing is forgotten") { forgotten() } to List(7) { "NotPaired" }.joinToString(" "),
    )

    @Test
    fun everyEventInEveryState() {
        for ((event, row) in table) {
            val expected = row.split(" ")
            states.forEachIndexed { index, before ->
                val name = "${event.name}, while ${before.name}"
                val happens = event.happens
                val after = before.happens()
                if (expected[index] == "-") assertEquals(name, before, after)
                else assertEquals(name, expected[index], after.name)
                assertEquals("$name, twice", after, after.happens())
            }
        }
    }

    /** What the screen says belongs to the state it says it in, whatever way led there. */
    @Test
    fun nothingIsLeftOverFromTheStateBefore() {
        for ((event, _) in table) {
            for (before in states) {
                val happens = event.happens
                val after = before.happens()
                val shown = after.shown
                val name = "${event.name}, while ${before.name}"
                assertEquals(name, shown.status == StreamConnectionStatus.Error, shown.failure != null)
                assertEquals(name, shown.status == StreamConnectionStatus.Pairing, shown.pairingPin != null)
                assertEquals(name, shown.status == StreamConnectionStatus.Connected, shown.connectedEpochMs != null)
                assertEquals(name, shown.status == StreamConnectionStatus.Reconnecting, shown.reconnectTry > 0)
                if (shown.status != StreamConnectionStatus.Connecting) assertNull(name, shown.stage)
                val mayReport = after.isStarting || after.isRunning
                if (!mayReport) assertEquals("$name: no report counts", StreamSession.NO_ENGINE, after.engine)
            }
        }
    }

    @Test
    fun theTries_areCountedUntilNoneIsLeft() {
        var session = dropped
        for (number in 1..MAX_RECONNECTS) {
            session = session.nextTry()
            assertEquals(number, session.shown.reconnectTry)
            session = session.tryBegins().failed(silent)
        }
        session = session.nextTry()
        assertEquals("Error", session.name)
        assertEquals("the last reason is shown", silent.message, session.shown.errorMessage)

        val back = dropped.nextTry().tryBegins().connected(epochMs = 9)
        assertEquals(2, back.failed(lost, canComeBack = true).shown.reconnectTry)
        assertEquals(1, back.ranWell().failed(lost, canComeBack = true).shown.reconnectTry)
        val used = back.copy(tries = MAX_RECONNECTS)
        assertEquals("Error", used.failed(lost, canComeBack = true).name)
    }

    @Test
    fun onlyAFailureThatMayPass_isFollowedByATry() {
        val passing = setOf(
            StreamFailure.LOST,
            StreamFailure.NO_ANSWER,
            StreamFailure.NOT_READY,
            StreamFailure.PAIRING_UNKNOWN,
            StreamFailure.ENGINE,
            StreamFailure.TAILSCALE,
            StreamFailure.AWAY_FROM_HOME,
            StreamFailure.TAILSCALE_SIGN_IN,
        )
        for (failure in StreamFailure.entries) {
            val next = trying.failed(StreamEnd(failure, "why")).nextTry()
            assertEquals(failure.name, if (failure in passing) "Dropped" else "Error", next.name)
        }
        val forced = trying.settingsChanged(config.copy(transportMode = StreamTransportMode.TAILNET))
        val signIn = StreamEnd(StreamFailure.TAILSCALE_SIGN_IN, "Sign in", "https://login.example.com/a/1")
        assertEquals("no other way is possible", signIn.loginUrl, forced.failed(signIn).nextTry().shown.loginUrl)
    }

    @Test
    fun changedSettings_waitForTheNextTry() {
        val changed = config.copy(codec = StreamCodec.AV1, start = 8)
        for (before in listOf(starting, pairing, running, dropped, trying)) {
            val after = before.settingsChanged(changed)
            assertEquals(before.name, before.shown, after.shown)
            assertEquals(before.name, changed, after.next)
        }
        for (before in listOf(idle, broken)) assertEquals(before, before.settingsChanged(changed))
        val used = dropped.settingsChanged(changed).nextTry().tryBegins().shown.session
        assertEquals(changed.copy(resumeOnly = true), used)
    }

    @Test
    fun aTry_neverClosesAnAppOnThePc() {
        val replacing = StreamSession.starting(config.copy(replaceRunningApp = true)).connected(epochMs = 5)
        val again = replacing.failed(lost, canComeBack = true).nextTry().tryBegins()
        assertEquals(config.copy(resumeOnly = true), again.shown.session)
    }
}
