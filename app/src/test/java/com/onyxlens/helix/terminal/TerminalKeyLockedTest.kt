package com.onyxlens.helix.terminal

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val LONG_MS = 600_000L

/** The key of the terminal locks when the sign-in gets old. "Sign in again" is the way back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class TerminalKeyLockedTest {

    private var works = false
    private var signIns = 0
    private var gate: CompletableDeferred<Unit>? = null

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private suspend fun signIn(): Boolean {
        signIns++
        gate?.await()
        return works
    }

    @Test
    fun signingInAgain_bringsBackEveryLockedTab() = runTest {
        val h = TerminalTransportHarness(this, ::signIn)
        h.connect("a").closes(1008, "DATA_EXPIRED")
        h.connect("b").closes(1008, "DATA_EXPIRED")
        runCurrent()
        assertEquals(TerminalConnectionState.DataExpired, h.last("a").state)
        assertEquals(TerminalConnectionState.DataExpired, h.last("b").state)

        works = true
        signIns = 0
        h.transport.signInAgain()
        runCurrent()
        assertEquals("one sign-in for both", 1, signIns)
        assertEquals(4, h.sockets.size)
        h.sockets.takeLast(2).forEach { it.shell() }
        runCurrent()
        assertEquals(TerminalConnectionState.Connected, h.last("a").state)
        assertEquals(TerminalConnectionState.Connected, h.last("b").state)
    }

    @Test
    fun reopenLocked_bringsBackLockedTabsWithoutCallingSignIn() = runTest {
        val h = TerminalTransportHarness(this, ::signIn)
        h.connect("a").closes(1008, "DATA_EXPIRED")
        h.connect("b").closes(1008, "DATA_EXPIRED")
        runCurrent()
        assertEquals(TerminalConnectionState.DataExpired, h.last("a").state)
        assertEquals(TerminalConnectionState.DataExpired, h.last("b").state)

        signIns = 0
        h.transport.reopenLocked()
        runCurrent()
        assertEquals("key is already unlocked so no re-auth loop", 0, signIns)
        assertEquals(4, h.sockets.size)
        h.sockets.takeLast(2).forEach { it.shell() }
        runCurrent()
        assertEquals(TerminalConnectionState.Connected, h.last("a").state)
        assertEquals(TerminalConnectionState.Connected, h.last("b").state)
    }

    @Test
    fun pressedTwice_signsInOnce() = runTest {
        val h = TerminalTransportHarness(this, ::signIn)
        h.connect().closes(1008, "DATA_EXPIRED")
        runCurrent()
        signIns = 0
        works = true
        val answer = CompletableDeferred<Unit>()
        gate = answer
        h.transport.signInAgain()
        h.transport.signInAgain()
        h.transport.reconnect(TerminalTransportHarness.TAB)
        runCurrent()
        assertEquals(TerminalProblem.SIGNING_IN, h.last().problem)
        answer.complete(Unit)
        runCurrent()
        assertEquals(1, signIns)
        assertEquals(2, h.sockets.size)
    }

    @Test
    fun aSignInThatDoesNotWork_staysLocked_andSaysSo() = runTest {
        val h = TerminalTransportHarness(this, ::signIn)
        h.connect().closes(1008, "DATA_EXPIRED")
        runCurrent()
        assertEquals(null, h.last().problem)

        h.transport.signInAgain()
        runCurrent()
        assertEquals(TerminalConnectionState.DataExpired, h.last().state)
        assertEquals(TerminalProblem.SIGN_IN_FAILED, h.last().problem)
        advanceTimeBy(600_000)
        runCurrent()
        assertEquals("only a press signs in again", 2, signIns)
        assertEquals(1, h.sockets.size)
    }

    /** The sign-in works and Termix still says locked, in each way in which it can say so. */
    @Test
    fun aKeyThatIsStillLockedAfterTheSignIn_isSaidToo() = runTest {
        val says = listOf<(ScriptedSocket) -> Unit>(
            { it.closes(1008, "Data access required") },
            { it.breaks(status = 401) },
            { it.says("""{"type":"error","code":"DATA_LOCKED","message":"Data locked - re-authenticate"}""") },
            { it.says("""{"type":"error","message":"Session expired - please log in again"}""") },
        )
        for ((index, stillLocked) in says.withIndex()) {
            works = false
            val h = TerminalTransportHarness(this, ::signIn)
            h.connect().closes(1008, "DATA_EXPIRED")
            runCurrent()
            works = true
            signIns = 0
            h.transport.signInAgain()
            runCurrent()
            // On the way the network changes. That is no reason to forget what the user asked for.
            h.transport.onNetworkChanged()
            runCurrent()
            h.sockets.last().open()
            stillLocked(h.sockets.last())
            wait(LONG_MS)
            assertEquals("way $index", TerminalConnectionState.DataExpired, h.last().state)
            assertEquals("way $index", TerminalProblem.SIGN_IN_FAILED, h.last().problem)
            assertEquals("way $index", 1, signIns)
        }
    }

    @Test
    fun aNetworkChangeDuringTheSignIn_doesNotEndIt() = runTest {
        for (worksAtOnce in listOf(true, false)) {
            works = false
            gate = null
            val h = TerminalTransportHarness(this, ::signIn)
            h.connect().closes(1008, "DATA_EXPIRED")
            runCurrent()
            signIns = 0
            works = worksAtOnce
            val answer = CompletableDeferred<Unit>()
            gate = answer
            h.transport.signInAgain()
            runCurrent()
            h.transport.onNetworkChanged()
            assertEquals(TerminalProblem.SIGNING_IN, h.last().problem)
            // The old network can take the first answer with it. The second one is the real one.
            val second = CompletableDeferred<Unit>()
            gate = second
            answer.complete(Unit)
            runCurrent()
            works = true
            second.complete(Unit)
            runCurrent()
            assertEquals(if (worksAtOnce) 1 else 2, signIns)
            h.sockets.last().shell()
            runCurrent()
            assertEquals(TerminalConnectionState.Connected, h.last().state)
        }
    }

    @Test
    fun aSignInThatNeverAnswers_endsAsFailed() = runTest {
        val h = TerminalTransportHarness(this, ::signIn)
        h.connect().closes(1008, "DATA_EXPIRED")
        runCurrent()
        gate = CompletableDeferred()
        h.transport.signInAgain()
        wait(TermixWebSocketTerminalTransport.SIGN_IN_WAIT_MS - 1)
        assertEquals(TerminalProblem.SIGNING_IN, h.last().problem)
        wait(1)
        assertEquals(TerminalProblem.SIGN_IN_FAILED, h.last().problem)
    }

    @Test
    fun aSignInWithItsOwnTimeLimit_endsAsFailedToo() = runTest {
        val h = TerminalTransportHarness(this, signIn = { withTimeout(5_000) { awaitCancellation() } })
        h.connect().closes(1008, "DATA_EXPIRED")
        wait(5_000)
        assertEquals(TerminalConnectionState.DataExpired, h.last().state)
        h.transport.signInAgain()
        wait(5_000)
        assertEquals(TerminalProblem.SIGN_IN_FAILED, h.last().problem)
    }

    @Test
    fun aTabClosedOrSignedOutDuringTheSignIn_doesNotOpenAgain() = runTest {
        val h = TerminalTransportHarness(this, ::signIn)
        h.connect().closes(1008, "DATA_EXPIRED")
        runCurrent()
        works = true
        val answer = CompletableDeferred<Unit>()
        gate = answer
        h.transport.signInAgain()
        runCurrent()
        h.transport.disconnectAll()
        answer.complete(Unit)
        advanceTimeBy(600_000)
        runCurrent()
        assertEquals(1, h.sockets.size)
        assertEquals(TerminalConnectionState.Disconnected, h.last().state)
    }

    @Test
    fun theConsoleSaysLockedInAnErrorFrame_andThatIsNotARefusal() = runTest {
        val h = TerminalTransportHarness(this, ::signIn)
        val socket = h.connect()
        socket.open()
        socket.refuses("Session expired - please log in again")
        runCurrent()
        assertEquals(1, signIns)
        assertEquals(TerminalConnectionState.DataExpired, h.last().state)
    }
}
