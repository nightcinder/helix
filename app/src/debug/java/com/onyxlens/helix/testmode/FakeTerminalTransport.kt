package com.onyxlens.helix.testmode

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.core.terminal.TerminalTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Stub terminal: connects at once, prints a banner and a prompt, echoes typed characters and answers each
 * entered line from [FakeShell]. No socket is opened. Some hosts and some commands show what can go wrong
 * (docs/testing.md).
 */
class FakeTerminalTransport(
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : TerminalTransport {
    private val shared = MutableSharedFlow<TerminalEvent>(extraBufferCapacity = 256)
    override val events: Flow<TerminalEvent> = shared.asSharedFlow()

    private val sessions = FakeSessions(shared, scope)

    override suspend fun connect(config: TerminalSessionConfig) = sessions.open(config)

    override suspend fun reconnect(tabId: String) {
        val config = sessions.configs[tabId] ?: return
        val state = lastState(tabId)?.state
        if (state != TerminalConnectionState.Connecting && state != TerminalConnectionState.Connected) {
            sessions.open(config)
        }
    }

    override fun lastState(tabId: String): TerminalEvent.StateChanged? = sessions.states[tabId]

    override suspend fun signInAgain() = sessions.unlock()

    override suspend fun sendInput(tabId: String, data: String) = sessions.type(tabId, data)

    override suspend fun resize(tabId: String, cols: Int, rows: Int) = Unit

    override suspend fun attachTmux(tabId: String, session: String) = Unit

    override suspend fun detachTmux(tabId: String) = Unit

    override suspend fun disconnect(tabId: String) = sessions.close(tabId)

    override suspend fun disconnectAll() {
        for (tabId in sessions.configs.keys.toList()) disconnect(tabId)
    }
}

private class FakeSessions(
    private val events: MutableSharedFlow<TerminalEvent>,
    private val scope: CoroutineScope,
) {
    val configs = ConcurrentHashMap<String, TerminalSessionConfig>()
    val states = ConcurrentHashMap<String, TerminalEvent.StateChanged>()
    private val lines = ConcurrentHashMap<String, StringBuilder>()
    private val later = ConcurrentHashMap<String, Job>()

    suspend fun open(config: TerminalSessionConfig) {
        later.remove(config.tabId)?.cancel()
        start(config)
    }

    private suspend fun start(config: TerminalSessionConfig) {
        val tabId = config.tabId
        configs[tabId] = config
        lines[tabId] = StringBuilder()
        say(tabId, TerminalConnectionState.Connecting)
        when (hostOf(tabId)) {
            REFUSING_HOST -> fail(tabId, TerminalProblem.REFUSED, "All configured authentication methods failed")
            in OFF_HOSTS -> after(tabId) {
                delay(OFF_HOST_MS)
                fail(tabId, TerminalProblem.REFUSED, "Timed out while waiting for handshake")
            }
            else -> showShell(tabId)
        }
    }

    suspend fun type(tabId: String, data: String) {
        if (states[tabId]?.state != TerminalConnectionState.Connected) return
        val line = lines.getOrPut(tabId) { StringBuilder() }
        val out = StringBuilder()
        var ending: String? = null
        for (ch in data) {
            when (ch) {
                '\r', '\n' -> {
                    val command = line.toString().trim()
                    ending = command.takeIf { it in ENDINGS }
                    out.append("\r\n").append(if (ending == null) FakeShell.answer(hostOf(tabId), command) else "")
                    line.clear()
                }
                '\u007f', '\b' -> if (line.isNotEmpty()) {
                    line.setLength(line.length - 1)
                    out.append("\b \b")
                }
                else -> if (ch >= ' ') {
                    line.append(ch)
                    out.append(ch)
                }
            }
        }
        if (out.isNotEmpty()) events.emit(TerminalEvent.Output(tabId, out.toString()))
        ending?.let { end(tabId, it) }
    }

    suspend fun unlock() {
        val locked = states.values.filter { it.state == TerminalConnectionState.DataExpired }.map { it.tabId }
        for (tabId in locked) {
            say(tabId, TerminalConnectionState.Reconnecting, TerminalProblem.SIGNING_IN)
            after(tabId) {
                delay(SIGN_IN_MS)
                configs[tabId]?.let { start(it) }
            }
        }
    }

    suspend fun close(tabId: String) {
        later.remove(tabId)?.cancel()
        configs.remove(tabId)
        lines.remove(tabId)
        say(tabId, TerminalConnectionState.Disconnected)
        states.remove(tabId)
    }

    private suspend fun end(tabId: String, command: String) = when (command) {
        "drop" -> after(tabId) {
            for (attempt in 1..TRIES_UNTIL_BACK) {
                val reason = "The connection to Termix failed"
                say(tabId, TerminalConnectionState.Reconnecting, TerminalProblem.LOST, reason, attempt)
                delay(TRY_MS)
            }
            showShell(tabId)
        }
        "lock" -> say(tabId, TerminalConnectionState.DataExpired)
        "code" -> fail(tabId, TerminalProblem.CODE_WANTED, "Host asks for totp_required")
        else -> say(tabId, TerminalConnectionState.Disconnected, TerminalProblem.ENDED)
    }

    private suspend fun showShell(tabId: String) {
        val host = hostOf(tabId)
        val up = TerminalEvent.StateChanged(tabId, TerminalConnectionState.Connected, "test-session-$tabId")
        states[tabId] = up
        events.emit(up)
        events.emit(TerminalEvent.Output(tabId, FakeShell.banner(host) + FakeShell.prompt(host)))
    }

    private suspend fun fail(tabId: String, problem: TerminalProblem, message: String) =
        say(tabId, TerminalConnectionState.Error, problem, message)

    private suspend fun say(
        tabId: String,
        state: TerminalConnectionState,
        problem: TerminalProblem? = null,
        message: String? = null,
        attempt: Int = 0,
    ) {
        val change = TerminalEvent.StateChanged(tabId, state, null, message, problem, attempt)
        states[tabId] = change
        events.emit(change)
    }

    private fun after(tabId: String, block: suspend () -> Unit) {
        later.put(tabId, scope.launch { block() })?.cancel()
    }

    private fun hostOf(tabId: String): String {
        val target = configs[tabId]?.target ?: return ""
        return target.hostName.ifBlank { "host-${target.hostId}" }
    }

    private companion object {
        const val REFUSING_HOST = "lab"
        val OFF_HOSTS = setOf("desktop", "edge")
        val ENDINGS = setOf("drop", "lock", "code", "exit")
        const val OFF_HOST_MS = 3_000L
        const val SIGN_IN_MS = 2_000L
        const val TRY_MS = 3_000L
        const val TRIES_UNTIL_BACK = 2
    }
}

/** Canned shell answers for [FakeTerminalTransport]. */
object FakeShell {
    fun banner(host: String): String = "Helix test mode: fake terminal on $host\r\n"

    fun prompt(host: String): String = "admin@$host:~$ "

    fun answer(host: String, line: String): String = respond(host, line) + prompt(host)

    /** Output for one entered [line], ending with a line break when it is not empty. */
    fun respond(host: String, line: String): String {
        val command = line.trim()
        return when {
            command.isEmpty() -> ""
            command == "hostname" -> "$host\r\n"
            command == "whoami" -> "admin\r\n"
            command == "uptime" -> " 22:13:20 up 3 days, 1 user, load average: 0.40, 0.30, 0.20\r\n"
            command.startsWith("echo ") -> command.removePrefix("echo ") + "\r\n"
            else -> "test mode: $command: command not available\r\n"
        }
    }
}
