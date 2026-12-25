package com.onyxlens.helix.terminal

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.terminal.TerminalTransportHarness.Companion.TAB
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

/** One way in which a connection can end, and what the tab then shows. */
private class End(
    val words: String,
    val state: TerminalConnectionState,
    val problem: TerminalProblem?,
    val afterShell: Boolean = true,
    val console: Boolean = false,
    val waitMs: Long = 0,
    val act: ScriptedSocket.() -> Unit = {},
)

private fun frame(
    frame: String,
    state: TerminalConnectionState,
    problem: TerminalProblem?,
    afterShell: Boolean = true,
    console: Boolean = false,
) = End("$frame afterShell=$afterShell console=$console", state, problem, afterShell, console) { says(frame) }

/** Something that happens to a tab whose connection is over. */
private class Later(val words: String, val act: suspend (TerminalTransportHarness, ScriptedSocket) -> Unit)

/** Every way to end against everything that can come after it. docs/upstream-contracts.md holds the frames. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class TerminalEndTableTest {

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private val shellEnds = listOf(
        frame("""{"type":"session_ended","code":0}""", GONE, TerminalProblem.ENDED),
        frame("""{"type":"session_ended","code":1}""", GONE, TerminalProblem.ENDED),
        frame("""{"type":"exit","exitCode":0}""", GONE, TerminalProblem.ENDED),
        frame("""{"type":"closed"}""", GONE, TerminalProblem.ENDED),
        frame("""{"type":"sessionTerminatedByOwner","reason":"Over"}""", GONE, TerminalProblem.ENDED),
        frame("""{"type":"disconnected","message":"Over"}""", GONE, TerminalProblem.ENDED, console = true),
        frame("""{"type":"disconnected","graceful":true}""", GONE, TerminalProblem.SHELL_GONE),
        frame("""{"type":"sessionTakenOver","message":"Elsewhere"}""", GONE, TerminalProblem.TAKEN_OVER),
    )

    private val refusals = listOf(
        """{"type":"error","message":"All configured authentication methods failed"}""",
        """{"type":"disconnected","message":"Connection closed"}""",
        """{"type":"disconnected","graceful":true}""",
        """{"type":"sessionExpired","sessionId":"s"}""",
        """{"type":"disconnected"}""",
    ).map { frame(it, FAILED, TerminalProblem.REFUSED, afterShell = false) } +
        frame("""{"type":"error"}""", FAILED, TerminalProblem.REFUSED, afterShell = false, console = true)

    private val prompts = mapOf(
        "password_required" to TerminalProblem.PASSWORD_WANTED,
        "passphrase_required" to TerminalProblem.PASSPHRASE_WANTED,
        "totp_required" to TerminalProblem.CODE_WANTED,
        "totp_retry" to TerminalProblem.CODE_WANTED,
        "auth_method_not_available" to TerminalProblem.LOGIN_METHOD_REFUSED,
        "warpgate_auth_required" to TerminalProblem.TERMIX_STEP_WANTED,
        "tailscale_check_required" to TerminalProblem.TERMIX_STEP_WANTED,
        "access_required" to TerminalProblem.TERMIX_STEP_WANTED,
        "host_key_verification_required" to TerminalProblem.TERMIX_STEP_WANTED,
        "host_key_changed" to TerminalProblem.TERMIX_STEP_WANTED,
        "something_new_required" to TerminalProblem.TERMIX_STEP_WANTED,
    ).map { (type, problem) -> frame("""{"type":"$type"}""", FAILED, problem, afterShell = false) }

    /** The sign-in of these tests never works, so a locked tab stays locked. */
    private val locked = listOf(
        frame("""{"type":"error","code":"DATA_EXPIRED","message":"Expired"}""", LOCKED, null),
        frame("""{"type":"error","code":"DATA_LOCKED","message":"Locked"}""", LOCKED, null, afterShell = false),
        frame(
            """{"type":"error","message":"Session expired - please log in again"}""",
            LOCKED,
            null,
            afterShell = false,
            console = true,
        ),
        End("close 1008", LOCKED, null) { closes(1008, "Data access required") },
        End("close 1008 before a shell", LOCKED, null, afterShell = false) { closes(1008) },
        End("handshake 401", LOCKED, null, afterShell = false) { breaks(status = 401) },
    )

    private val silence = listOf(false, true).map { console ->
        End("silence console=$console", FAILED, TerminalProblem.NO_ANSWER, false, console, waitMs = 130_000)
    }

    private val lost = listOf(1000, 1001, 1006, 1011, 4000).map { code ->
        End("close $code", BACK, TerminalProblem.LOST) { closes(code) }
    } + End("failure", BACK, TerminalProblem.LOST) { breaks() } +
        frame("""{"type":"disconnected","message":"Connection lost"}""", BACK, TerminalProblem.LOST)

    private val fromTheSocket = listOf(1000, 1006, 1008).map { code ->
        Later("close $code") { _, socket -> socket.closes(code) }
    } + Later("failure") { _, socket -> socket.breaks() } + listOf(
        """{"type":"connected"}""",
        """{"type":"output","data":"late"}""",
        """{"type":"error","code":"DATA_EXPIRED","message":"late"}""",
        """{"type":"disconnected","message":"Connection closed"}""",
        """{"type":"session_ended","code":0}""",
        """{"type":"password_required"}""",
    ).map { late -> Later("late $late") { _, socket -> socket.says(late) } }

    private val networkChange = Later("network change") { h, _ -> h.transport.onNetworkChanged() }
    private val signInAgain = Later("Sign in again") { h, _ -> h.transport.signInAgain() }

    private suspend fun TestScope.play(end: End): Pair<TerminalTransportHarness, ScriptedSocket> {
        val h = TerminalTransportHarness(this, signIn = { false })
        val socket = h.connect(console = end.console)
        if (end.afterShell) socket.shell() else socket.open()
        if (end.waitMs > 0) wait(end.waitMs)
        end.act(socket)
        return h to socket
    }

    private fun checkRest(words: String, end: End, h: TerminalTransportHarness) {
        assertEquals(words, end.state, h.last().state)
        assertEquals(words, end.problem, h.last().problem)
        assertEquals("$words, second window", h.last(), h.transport.lastState(TAB))
    }

    @Test
    fun aShellThatIsOver_staysOver_whateverComesLater() = runTest { shellEnds.forEach { staysOver(it) } }

    @Test
    fun aRefusedLogin_isNeverRepeated_whateverComesLater() = runTest { refusals.forEach { staysOver(it) } }

    @Test
    fun aLoginThatNeedsAnAnswer_isNeverRepeated_whateverComesLater() = runTest { prompts.forEach { staysOver(it) } }

    @Test
    fun aLockedKeyOrAHostThatHangs_waitsForTheUser_whateverComesLater() = runTest {
        (locked + silence).forEach { staysOver(it) }
    }

    /** The first later event comes before anything of the end was handed on, the second one after it. */
    private suspend fun TestScope.staysOver(end: End) {
        // On a locked tab "Sign in again" does something: TerminalKeyLockedTest.
        val laters = fromTheSocket + networkChange + listOfNotNull(signInAgain.takeIf { end.state != LOCKED })
        for (first in laters) for (second in laters) {
            val words = "${end.words}, then ${first.words}, then ${second.words}"
            val (h, socket) = play(end)
            first.act(h, socket)
            runCurrent()
            checkRest(words, end, h)
            val said = h.events.size
            second.act(h, socket)
            wait(LONG_MS)

            checkRest(words, end, h)
            assertEquals("$words: said something", said, h.events.size)
            assertEquals("$words: connected by itself", 1, h.sockets.size)
            assertTrue("$words: socket still open", socket.closed)
            assertFalse("$words: took text", h.transport.trySendInput(TAB, "ls"))
        }
    }

    @Test
    fun afterEveryEnd_reconnectWorks() = runTest {
        for (end in shellEnds + refusals + prompts + locked + silence + lost) {
            val (h, _) = play(end)
            runCurrent()
            h.transport.reconnect(TAB)
            assertEquals(end.words, 2, h.sockets.size)
            h.sockets.last().shell()
            wait(LONG_MS)
            assertEquals(end.words, TerminalConnectionState.Connected, h.last().state)
            assertEquals(end.words, 2, h.sockets.size)
            assertTrue(end.words, h.transport.trySendInput(TAB, "ls"))
        }
    }

    @Test
    fun whatIsLost_comesBackByItself_andIsNeverCalledEnded() = runTest {
        val laters = fromTheSocket + networkChange + signInAgain
        for (end in lost) for (first in laters) for (second in laters) {
            val words = "${end.words}, then ${first.words}, then ${second.words}"
            val (h, socket) = play(end)
            first.act(h, socket)
            runCurrent()
            checkRest(words, end, h)
            assertFalse("$words: took text", h.transport.trySendInput(TAB, "ls"))
            second.act(h, socket)
            wait(1_000)
            val changes = listOf(first, second).count { it === networkChange }
            assertEquals(words, 1 + maxOf(1, changes), h.sockets.size)

            h.sockets.last().shell()
            wait(LONG_MS)
            assertEquals(words, TerminalConnectionState.Connected, h.last().state)
            assertEquals(words, 1 + maxOf(1, changes), h.sockets.size)
            assertTrue(words, h.states().none { it.problem == TerminalProblem.ENDED })
        }
    }

    /** Helix stopped trying. The connection is still lost and not ended, so a new network is worth a new try. */
    @Test
    fun afterTheLastTry_onlyANewNetworkOrTheUserConnects() = runTest {
        for (later in fromTheSocket + signInAgain + networkChange) {
            val h = TerminalTransportHarness(this, signIn = { false })
            h.connect().shell()
            repeat(7) {
                h.sockets.last().breaks()
                wait(30_001)
            }
            assertEquals(FAILED, h.last().state)
            assertEquals(TerminalProblem.LOST, h.last().problem)
            later.act(h, h.sockets.last())
            wait(1_000)
            assertEquals(later.words, if (later === networkChange) 8 else 7, h.sockets.size)
        }
    }

    @Test
    fun aTabThatTheUserClosed_staysClosed() = runTest {
        val reconnect = Later("Reconnect") { h, _ -> h.transport.reconnect(TAB) }
        for (signOut in listOf(false, true)) for (later in fromTheSocket + networkChange + signInAgain + reconnect) {
            val words = "signOut=$signOut, then ${later.words}"
            val h = TerminalTransportHarness(this, signIn = { true })
            val socket = h.connect()
            socket.shell()
            if (signOut) h.transport.disconnectAll() else h.transport.disconnect(TAB)
            later.act(h, socket)
            wait(LONG_MS)
            assertEquals(words, GONE, h.last().state)
            assertNull(words, h.last().problem)
            assertNull(words, h.transport.lastState(TAB))
            assertEquals(words, 1, h.sockets.size)
        }
    }

    private companion object {
        val GONE = TerminalConnectionState.Disconnected
        val FAILED = TerminalConnectionState.Error
        val LOCKED = TerminalConnectionState.DataExpired
        val BACK = TerminalConnectionState.Reconnecting
    }
}
