package com.onyxlens.helix.terminal

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The key of the terminal locks when the sign-in gets old. "Sign in again" is the way back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class TerminalKeyLockedTest {

    private var works = false
    private var signIns = 0
    private var gate: CompletableDeferred<Unit>? = null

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
