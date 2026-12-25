package com.onyxlens.helix.terminal

import android.util.Log
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

/** What a terminal needs from Termix and from the app. */
internal interface TerminalAccess {
    val scope: CoroutineScope
    val json: Json
    val queue: TerminalEventQueue
    val canSignIn: Boolean

    fun nowMs(): Long

    /** A fresh ticket for one socket: Termix takes each only once, within 60 seconds. */
    suspend fun ticket(tabId: String): TicketAnswer

    fun open(target: TerminalTarget, ticket: String, listener: WebSocketListener): WebSocket

    /** True when the key is unlocked. Comes back within a minute. */
    suspend fun signIn(): Boolean
}

internal sealed interface TicketAnswer {
    data class Ticket(val value: String) : TicketAnswer
    data class None(val end: TerminalEnd) : TicketAnswer
}

/**
 * One connection: a ticket, a socket and at most one shell. It ends once. The first end counts, from the moment it is
 * known, and what comes after it is not heard any more. [lock] is the one of its tab.
 */
internal class TerminalConnection(
    private val config: () -> TerminalSessionConfig,
    private val access: TerminalAccess,
    private val lock: Any,
    private val tab: Owner,
) {
    interface Owner {
        fun onShell(sessionId: String?)
        fun onOutput(data: String)
        fun onComplaint(words: String)
        fun onEnd(end: TerminalEnd)
    }

    private var socket: WebSocket? = null
    private var silence: Job? = null
    private var over = false
    private var upAtMs: Long? = null
    private var shellConfirmed = false

    /** The job is done when the socket is asked for, or cannot be. */
    fun dial(): Job = access.scope.launch {
        val answer = access.ticket(config().tabId)
        synchronized(lock) {
            if (!over) {
                when (answer) {
                    is TicketAnswer.Ticket -> {
                        socket = access.open(config().target, answer.value, Ear())
                        watchSilence()
                    }
                    is TicketAnswer.None -> finish(answer.end)
                }
            }
        }
    }

    /** True when a shell ran here for so long that the count of tries starts again. */
    fun ranWell(): Boolean =
        upAtMs?.let { access.nowMs() - it >= TermixWebSocketTerminalTransport.STABLE_SHELL_MS } == true

    fun send(frame: JsonObject): Boolean = synchronized(lock) {
        !over && socket?.send(access.json.encodeToString(JsonObject.serializer(), frame)) == true
    }

    /** False without a shell: Termix would take the text and drop it. */
    fun type(data: String): Boolean = synchronized(lock) { upAtMs != null && send(inputFrame(data)) }

    /** The tab no longer wants this connection. With [abort] the network under it is gone. */
    fun hangUp(reason: String, abort: Boolean = false) {
        if (over) return
        over = true
        silence?.cancel()
        socket?.close(TermixWebSocketTerminalTransport.WS_CLOSE_NORMAL, reason)
        if (abort) socket?.cancel()
    }

    private fun finish(end: TerminalEnd) {
        if (over) return
        hangUp("Over")
        tab.onEnd(end)
    }

    private fun hear(text: String) {
        val console = config().target is TerminalTarget.DockerConsole
        when (val news = readFrame(text, access.json, LineFacts(shellConfirmed, console))) {
            FrameNews.Nothing -> Unit
            FrameNews.Ping -> send(plainFrame("pong"))
            is FrameNews.ShellRuns -> shellRuns(news.sessionId, confirmed = true)
            is FrameNews.Output -> {
                if (news.ofShell && upAtMs == null) shellRuns(sessionId = null, confirmed = false)
                tab.onOutput(news.data)
            }
            is FrameNews.Complaint -> tab.onComplaint(news.words)
            is FrameNews.Ends -> finish(news.end)
        }
        watchSilence()
    }

    private fun shellRuns(sessionId: String?, confirmed: Boolean) {
        if (upAtMs == null) upAtMs = access.nowMs()
        if (confirmed) shellConfirmed = true
        tab.onShell(sessionId)
    }

    /** Counts from the last word of the server: Termix reports each step of a login, and each has its own time. */
    private fun watchSilence() {
        silence?.cancel()
        if (over || upAtMs != null) return
        val limit = TermixWebSocketTerminalTransport.silenceLimitMs(config().target)
        silence = access.scope.launch {
            delay(limit)
            synchronized(lock) {
                val seconds = TimeUnit.MILLISECONDS.toSeconds(limit)
                if (upAtMs == null) finish(TerminalEnd(Ending.NO_ANSWER, "No answer for $seconds seconds", BY_HELIX))
            }
        }
    }

    private inner class Ear : WebSocketListener() {
        private val decoder = IncrementalUtf8Decoder()

        override fun onOpen(webSocket: WebSocket, response: Response) = whileOn {
            webSocket.send(buildHandshakeJson(config(), access.json))
            watchSilence()
        }

        override fun onMessage(webSocket: WebSocket, text: String) = whileOn { hear(text) }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = whileOn {
            decoder.decode(bytes.toByteArray()).takeIf { it.isNotEmpty() }?.let { hear(it) }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = closed(code, reason)

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = closed(code, reason)

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = whileOn {
            finish(endOfFailure(config().tabId, t, response?.code))
        }

        private fun closed(code: Int, reason: String) = whileOn {
            Log.w(TERMINAL_LOG_TAG, "Termix closed tab=${config().tabId} with $code \"$reason\"")
            finish(endOfClose(code, reason))
        }

        private inline fun whileOn(block: () -> Unit) = synchronized(lock) { if (!over) block() }
    }
}
