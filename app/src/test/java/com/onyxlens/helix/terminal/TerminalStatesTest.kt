package com.onyxlens.helix.terminal

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.terminal.TerminalTransportHarness.Companion.TAB
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val LONG_MS = 300_000L

/** The pause before the last try. Shorter than the wait for a shell. */
private const val LONGEST_PAUSE_MS = 32_000L
private const val STABLE_MS = TermixWebSocketTerminalTransport.STABLE_SHELL_MS
private val SSH = TerminalTarget.SshHost(hostId = 1, hostName = "core")
private val SSH_LIMIT_MS = TermixWebSocketTerminalTransport.silenceLimitMs(SSH)

/** What a tab says about its connection, and which connections are made again without being asked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class TerminalStatesTest {

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun anOpenSocketIsNotAShell() = runTest {
        val h = TerminalTransportHarness(this)
        val socket = h.connect()
        socket.open()
        runCurrent()
        assertEquals(TerminalConnectionState.Connecting, h.last().state)

        socket.says("""{"type":"connected","data":{"shell":"sh"}}""")
        runCurrent()
        assertEquals(TerminalConnectionState.Connected, h.last().state)
        assertEquals(h.last(), h.transport.lastState(TAB))
    }

    @Test
    fun aServerThatOnlySendsOutput_isConnectedToo() = runTest {
        val h = TerminalTransportHarness(this)
        val socket = h.connect()
        socket.open()
        socket.says("""{"type":"output","data":"$ "}""")
        runCurrent()
        assertEquals(TerminalConnectionState.Connected, h.last().state)
    }

    @Test
    fun aRefusedLogin_saysTermixWords_andIsNeverTriedAgainByItself() = runTest {
        val h = TerminalTransportHarness(this)
        val socket = h.connect()
        socket.open()
        socket.refuses("All configured authentication methods failed")
        runCurrent()
        assertEquals(TerminalProblem.REFUSED, h.last().problem)
        assertEquals("All configured authentication methods failed", h.last().message)

        socket.closes()
        wait(LONG_MS)
        assertEquals(1, h.sockets.size)
        assertEquals(TerminalConnectionState.Error, h.last().state)
        assertEquals(TerminalProblem.REFUSED, h.last().problem)
    }

    @Test
    fun aRefusedLogin_isNotTriedAgainWhenTheNetworkChanges() = runTest {
        val h = TerminalTransportHarness(this)
        val socket = h.connect()
        socket.open()
        socket.refuses("All configured authentication methods failed")
        runCurrent()

        h.transport.onNetworkChanged()
        wait(LONG_MS)
        assertEquals(1, h.sockets.size)
        assertTrue(socket.closed)
        assertEquals(TerminalProblem.REFUSED, h.last().problem)
    }

    @Test
    fun aRefusalAfterABanner_isNotTriedAgainEither() = runTest {
        val h = TerminalTransportHarness(this)
        val socket = h.connect()
        socket.open()
        socket.says("""{"type":"output","data":"Authorized use only"}""")
        socket.refuses("All configured authentication methods failed")
        socket.closes()
        wait(LONG_MS)
        assertEquals(1, h.sockets.size)
        assertEquals(TerminalProblem.REFUSED, h.last().problem)
    }

    @Test
    fun aRefusalDuringTheAutomaticTries_endsThem() = runTest {
        val h = TerminalTransportHarness(this)
        h.connect().shell()
        wait(STABLE_MS)
        h.sockets.last().breaks()
        wait(1_000)
        assertEquals(2, h.sockets.size)

        h.sockets.last().open()
        h.sockets.last().refuses("Wrong key")
        h.sockets.last().closes()
        wait(LONG_MS)
        assertEquals(2, h.sockets.size)
        assertEquals("Wrong key", h.last().message)
    }

    /** The words of Termix for a host that is still starting. */
    private val unreachable = listOf(
        "SSH error: Connection refused. The server may not be running or the port may be incorrect.",
        "SSH error: Network unreachable. Check your network configuration and routing.",
        "SSH error: Connection timed out. Check your network connection and server availability.",
        "SSH error: Could not resolve hostname or connect to server.",
        "SSH error: DNS lookup temporarily failed. Check the Docker/container DNS configuration or try again.",
        "SSH error: connect EHOSTUNREACH 192.0.2.10:22",
    )

    @Test
    fun aConnectionThatEndsBeforeAnyLogin_isTriedAgain() = runTest {
        val rare = listOf(
            "SSH error: Connection lost before handshake",
            "SSH error: connect EHOSTDOWN 192.0.2.10:22",
        )
        for (words in rare) {
            val h = TerminalTransportHarness(this)
            h.connect().shell()
            wait(STABLE_MS)
            h.sockets.last().says("""{"type":"disconnected","message":"Connection lost"}""")
            wait(LONGEST_PAUSE_MS)
            h.sockets.last().open()
            h.sockets.last().refuses(words)
            wait(LONGEST_PAUSE_MS)
            assertEquals(words, 3, h.sockets.size)
        }
    }

    @Test
    fun aHostThatIsStillStarting_keepsItsAutomaticTries() = runTest {
        val h = TerminalTransportHarness(this)
        h.connect().shell()
        wait(STABLE_MS)
        h.sockets.last().says("""{"type":"disconnected","message":"Connection lost"}""")
        unreachable.forEachIndexed { index, words ->
            wait(LONGEST_PAUSE_MS)
            assertEquals("before: $words", index + 2, h.sockets.size)
            h.sockets.last().open()
            h.sockets.last().refuses(words)
            runCurrent()
        }
        assertEquals("the tries are used up", TerminalConnectionState.Error, h.last().state)
        assertEquals(TerminalProblem.LOST, h.last().problem)

        h.transport.onNetworkChanged()
        runCurrent()
        assertEquals(unreachable.size + 2, h.sockets.size)
        h.sockets.last().shell()
        assertEquals(TerminalConnectionState.Connected, h.last().state)
    }

    @Test
    fun aHostThatNeverAnswered_saysSoAtOnce_andIsNotTriedAgain() = runTest {
        for (words in unreachable) {
            val h = TerminalTransportHarness(this)
            h.connect().open()
            h.sockets.last().refuses(words)
            wait(LONG_MS)
            assertEquals(words, 1, h.sockets.size)
            assertEquals(TerminalProblem.REFUSED, h.last().problem)
            assertEquals(words, h.last().message)
        }
    }

    /** Each of these can come after a login was tried. */
    @Test
    fun anUnclearErrorDuringTheAutomaticTries_endsThem() = runTest {
        val unclear = listOf(
            "SSH error: Authentication failed. Please check your username and password/key.",
            "SSH error: Connection was reset. This may be due to network issues or server timeout.",
            "SSH error: Timed out while waiting for handshake",
            "SSH connection timeout",
            "Something new",
        )
        for (words in unclear) {
            val h = TerminalTransportHarness(this)
            h.connect().shell()
            wait(STABLE_MS)
            h.sockets.last().breaks()
            wait(1_000)
            h.sockets.last().open()
            h.sockets.last().refuses(words)
            wait(LONG_MS)
            assertEquals(words, 2, h.sockets.size)
            assertEquals(words, TerminalProblem.REFUSED, h.last().problem)
        }
    }

    @Test
    fun aHostThatAsksForSomething_saysWhat_andIsNotAskedAgain() = runTest {
        val prompts = mapOf(
            "password_required" to TerminalProblem.PASSWORD_WANTED,
            "passphrase_required" to TerminalProblem.PASSPHRASE_WANTED,
            "totp_required" to TerminalProblem.CODE_WANTED,
            "auth_method_not_available" to TerminalProblem.LOGIN_METHOD_REFUSED,
        )
        for ((frame, problem) in prompts) {
            val h = TerminalTransportHarness(this)
            val socket = h.connect()
            socket.open()
            socket.says("""{"type":"$frame"}""")
            runCurrent()
            assertEquals(problem, h.last().problem)
            assertTrue(socket.closed)

            h.transport.onNetworkChanged()
            wait(LONG_MS)
            assertEquals(frame, 1, h.sockets.size)
            assertEquals(problem, h.last().problem)
        }
    }

    @Test
    fun aHostThatHangs_endsWithAReason_andIsNotTriedAgain() = runTest {
        val h = TerminalTransportHarness(this)
        val socket = h.connect()
        socket.open()
        wait(SSH_LIMIT_MS - 1)
        assertEquals(TerminalConnectionState.Connecting, h.last().state)
        wait(1)
        assertEquals(TerminalProblem.NO_ANSWER, h.last().problem)
        assertTrue(socket.closed)

        // Too late: that connection is gone.
        socket.says("""{"type":"connected"}""")
        wait(LONG_MS)
        assertEquals(TerminalProblem.NO_ANSWER, h.last().problem)
        assertEquals(1, h.sockets.size)
    }

    /** Termix gives each step of a login its own time, and says which step it is at. */
    @Test
    fun aSlowLoginThatGoesOn_isNotCutOff() = runTest {
        val h = TerminalTransportHarness(this)
        val socket = h.connect()
        socket.open()
        repeat(3) {
            wait(SSH_LIMIT_MS - 1)
            socket.says("""{"type":"connection_log","data":{"stage":"auth","message":"Authenticating"}}""")
        }
        runCurrent()
        assertEquals(TerminalConnectionState.Connecting, h.last().state)
        assertTrue("SSH takes as long as Termix waits", SSH_LIMIT_MS > 120_000)

        wait(SSH_LIMIT_MS)
        assertEquals(TerminalProblem.NO_ANSWER, h.last().problem)
    }

    @Test
    fun aFrameThatHelixDoesNotKnow_isNoShellAndIsNotPrinted() = runTest {
        val h = TerminalTransportHarness(this)
        val socket = h.connect()
        socket.open()
        socket.says("""{"type":"cwd","data":"/srv"}""")
        runCurrent()
        assertEquals(TerminalConnectionState.Connecting, h.last().state)
        assertTrue(h.events.none { it is TerminalEvent.Output })
        assertFalse(h.transport.trySendInput(TAB, "ls"))
    }

    @Test
    fun aFirstTicketThatCannotBeHad_isTriedAgain() = runTest {
        val h = TerminalTransportHarness(this)
        h.ticketFails = true
        h.transport.connect(config())
        runCurrent()
        assertEquals(TerminalProblem.NO_CONNECTION, h.last().problem)
        h.ticketFails = false
        wait(1_000)
        h.sockets.single().shell()
        runCurrent()
        assertEquals(TerminalConnectionState.Connected, h.last().state)
    }

    @Test
    fun aLostConnection_isToldApartFromOneThatNeverWas() = runTest {
        val h = TerminalTransportHarness(this)
        h.connect().breaks()
        runCurrent()
        assertEquals(TerminalProblem.NO_CONNECTION, h.last().problem)
        assertEquals(1, h.last().attempt)

        wait(1_000)
        h.sockets.last().shell()
        wait(STABLE_MS)
        h.sockets.last().breaks()
        runCurrent()
        assertEquals(TerminalConnectionState.Reconnecting, h.last().state)
        assertEquals(TerminalProblem.LOST, h.last().problem)
        assertEquals("The connection to Termix failed", h.last().message)
        assertEquals("a shell that ran for a while starts a new count", 1, h.last().attempt)
    }

    @Test
    fun aShellThatBreaksAtOnceEveryTime_isGivenUp() = runTest {
        val h = TerminalTransportHarness(this)
        h.connect()
        repeat(7) {
            h.sockets.last().shell()
            runCurrent()
            h.sockets.last().closes()
            wait(30_001)
        }
        wait(LONG_MS)
        assertEquals(7, h.sockets.size)
        assertEquals(TerminalConnectionState.Error, h.last().state)
        assertEquals(TerminalProblem.LOST, h.last().problem)
    }

    @Test
    fun reconnectPressedTwice_makesOneConnection() = runTest {
        val h = TerminalTransportHarness(this)
        val socket = h.connect()
        socket.open()
        socket.refuses("Host not found")
        runCurrent()

        val gate = CompletableDeferred<Unit>()
        h.ticketGate = gate
        backgroundScope.launch { h.transport.reconnect(TAB) }
        backgroundScope.launch { h.transport.reconnect(TAB) }
        runCurrent()
        assertEquals(TerminalConnectionState.Connecting, h.last().state)
        gate.complete(Unit)
        wait(1_000)
        assertEquals(2, h.sockets.size)

        h.sockets.last().shell()
        runCurrent()
        h.transport.reconnect(TAB)
        assertEquals("a tab that works is left alone", 2, h.sockets.size)
    }

    @Test
    fun reconnectWhileATryWaits_replacesIt() = runTest {
        val h = TerminalTransportHarness(this)
        h.connect().breaks()
        runCurrent()
        h.transport.reconnect(TAB)
        assertEquals(2, h.sockets.size)
        h.sockets.last().shell()
        wait(LONG_MS)
        assertEquals(2, h.sockets.size)
        assertEquals(TerminalConnectionState.Connected, h.last().state)
    }

    @Test
    fun aTabClosedWhileItConnects_staysClosed() = runTest {
        val h = TerminalTransportHarness(this)
        val gate = CompletableDeferred<Unit>()
        h.ticketGate = gate
        backgroundScope.launch { h.transport.connect(config()) }
        runCurrent()
        h.transport.disconnect(TAB)
        gate.complete(Unit)
        wait(LONG_MS)
        assertEquals(0, h.sockets.size)
        assertEquals(TerminalConnectionState.Disconnected, h.last().state)
        assertNull(h.transport.lastState(TAB))
    }

    @Test
    fun aWindowThatClosesWhileItsTabConnects_doesNotLeaveItConnecting() = runTest {
        val h = TerminalTransportHarness(this)
        val gate = CompletableDeferred<Unit>()
        h.ticketGate = gate
        val window = backgroundScope.launch { h.transport.connect(config()) }
        runCurrent()
        window.cancel()
        gate.complete(Unit)
        runCurrent()
        h.sockets.single().shell()
        runCurrent()
        assertEquals(TerminalConnectionState.Connected, h.last().state)
    }

    @Test
    fun aShellThatEnded_saysSo_andIsNotReopenedByANetworkChange() = runTest {
        val h = TerminalTransportHarness(this)
        h.connect().shell()
        h.sockets.last().says("""{"type":"session_ended","code":0}""")
        runCurrent()
        assertEquals(TerminalProblem.ENDED, h.last().problem)

        h.transport.onNetworkChanged()
        wait(LONG_MS)
        assertEquals(1, h.sockets.size)
        assertEquals(TerminalProblem.ENDED, h.last().problem)

        h.transport.reconnect(TAB)
        assertEquals(2, h.sockets.size)
    }

    @Test
    fun anErrorInARunningShell_doesNotEndIt() = runTest {
        val h = TerminalTransportHarness(this)
        h.connect().shell()
        h.sockets.last().refuses("tmux is not installed")
        runCurrent()
        assertEquals(TerminalConnectionState.Connected, h.last().state)
    }

    @Test
    fun textIsOnlyTakenByAConnectionThatIsThere() = runTest {
        val h = TerminalTransportHarness(this)
        assertFalse(h.transport.trySendInput(TAB, "ls"))
        val socket = h.connect()
        socket.shell()
        runCurrent()
        assertTrue(h.transport.trySendInput(TAB, "ls"))
        socket.taking = false
        assertFalse(h.transport.trySendInput(TAB, "ls"))
    }

    private fun config() = TerminalSessionConfig(tabId = TAB, target = SSH)
}
