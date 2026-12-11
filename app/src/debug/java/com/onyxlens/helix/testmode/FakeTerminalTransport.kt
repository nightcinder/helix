package com.onyxlens.helix.testmode

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.core.terminal.TerminalTransport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Stub terminal: connects at once, prints a banner and a prompt, echoes typed characters and answers each
 * entered line from [FakeShell]. No socket is opened.
 */
class FakeTerminalTransport : TerminalTransport {
    private val shared = MutableSharedFlow<TerminalEvent>(extraBufferCapacity = 256)
    override val events: Flow<TerminalEvent> = shared.asSharedFlow()

    private val lines = ConcurrentHashMap<String, StringBuilder>()
    private val hostNames = ConcurrentHashMap<String, String>()

    override suspend fun connect(config: TerminalSessionConfig) {
        val tabId = config.tabId
        val host = config.target.hostName.ifBlank { "host-${config.target.hostId}" }
        hostNames[tabId] = host
        lines[tabId] = StringBuilder()
        shared.emit(TerminalEvent.StateChanged(tabId, TerminalConnectionState.Connecting))
        shared.emit(TerminalEvent.StateChanged(tabId, TerminalConnectionState.Connected, sessionId = "test-session-$tabId"))
        shared.emit(TerminalEvent.Output(tabId, FakeShell.banner(host) + FakeShell.prompt(host)))
    }

    override suspend fun sendInput(tabId: String, data: String) {
        val host = hostNames[tabId] ?: return
        val line = lines.getOrPut(tabId) { StringBuilder() }
        val out = StringBuilder()
        for (ch in data) {
            when (ch) {
                '\r', '\n' -> {
                    out.append("\r\n").append(FakeShell.respond(host, line.toString()))
                    out.append(FakeShell.prompt(host))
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
        if (out.isNotEmpty()) shared.emit(TerminalEvent.Output(tabId, out.toString()))
    }

    override suspend fun resize(tabId: String, cols: Int, rows: Int) = Unit

    override suspend fun attachTmux(tabId: String, session: String) = Unit

    override suspend fun detachTmux(tabId: String) = Unit

    override suspend fun disconnect(tabId: String) {
        lines.remove(tabId)
        hostNames.remove(tabId)
        shared.emit(TerminalEvent.StateChanged(tabId, TerminalConnectionState.Disconnected))
    }

    override suspend fun disconnectAll() {
        for (tabId in hostNames.keys.toList()) disconnect(tabId)
    }
}

/** Canned shell answers for [FakeTerminalTransport]. */
object FakeShell {
    fun banner(host: String): String = "Helix test mode: fake terminal on $host\r\n"

    fun prompt(host: String): String = "admin@$host:~$ "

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
