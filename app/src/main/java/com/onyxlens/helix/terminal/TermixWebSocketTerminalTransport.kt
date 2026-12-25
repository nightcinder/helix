package com.onyxlens.helix.terminal

import android.util.Log
import com.onyxlens.helix.api.DefaultTermixJson
import com.onyxlens.helix.core.api.TermixApi
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalSize
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.core.terminal.TerminalTransport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.ContinuationInterceptor

/**
 * Termix WebSocket transport for SSH terminals (`/plugin-ws/ssh-terminal/terminal`)
 * and Docker container interactive consoles (`/plugin-ws/docker/console`).
 *
 * Handshake authentication:
 * 1. Mints a 60s single-use ticket via [TermixApi.createWsTicket] (`POST /users/ws-ticket`).
 * 2. Connects with `Sec-WebSocket-Protocol: termix.jwt.<ticket>`.
 * 3. Sends initial `connectToHost` (SSH) or `connect` (Docker console) frame on open.
 *
 * [TerminalConnection] is one connection, [TerminalTab] is a tab with the connection it has now, and [Ending] says what
 * follows when one ends.
 */
class TermixWebSocketTerminalTransport(
    private val client: WebSocket.Factory,
    private val termixApi: TermixApi,
    private val baseUrlProvider: () -> String,
    private val json: Json = DefaultTermixJson,
    private val onDataExpiredReauth: (suspend () -> Boolean)? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clockMs: () -> Long = System::currentTimeMillis,
    eventDispatcher: CoroutineDispatcher? = null,
) : TerminalTransport {

    constructor(
        client: OkHttpClient,
        termixApi: TermixApi,
        baseUrl: String = AuthentikConfig.DEFAULT_TERMIX_URL,
        json: Json = DefaultTermixJson,
        onDataExpiredReauth: (suspend () -> Boolean)? = null,
    ) : this(
        client = client,
        termixApi = termixApi,
        baseUrlProvider = { baseUrl },
        json = json,
        onDataExpiredReauth = onDataExpiredReauth,
    )

    companion object {
        const val SSH_WS_PATH = "/plugin-ws/ssh-terminal/terminal"
        const val DOCKER_CONSOLE_WS_PATH = "/plugin-ws/docker/console"
        const val SUBPROTOCOL_PREFIX = "termix.jwt."
        const val WS_CLOSE_NORMAL = 1000
        const val MAX_RECONNECT_ATTEMPTS = 6
        const val REAUTH_MIN_INTERVAL_MS = 60_000L

        /** A sign-in that takes longer counts as failed, so that the tab can say so. */
        const val SIGN_IN_WAIT_MS = 60_000L

        /** Termix gives each step of an SSH login up to 120 s and then says so itself. */
        private const val SSH_SILENCE_MS = 130_000L

        /** The console gives its SSH connection 65 s, and then looks for a shell in the container. */
        private const val CONSOLE_SILENCE_MS = 90_000L

        /** A shell that ran this long ends the count of tries, so one that breaks at once cannot go on for ever. */
        const val STABLE_SHELL_MS = 10_000L

        private const val BACKOFF_BASE_MS = 1_000L
        private const val BACKOFF_MAX_MS = 30_000L

        /** How long the server may say nothing at all before there is a shell. Longer than Termix itself waits. */
        fun silenceLimitMs(target: TerminalTarget): Long = when (target) {
            is TerminalTarget.SshHost -> SSH_SILENCE_MS
            is TerminalTarget.DockerConsole -> CONSOLE_SILENCE_MS
        }

        /** 1 s, 2 s, 4 s ... capped at 30 s. [attempt] is 1-based. */
        fun backoffDelayMs(attempt: Int): Long =
            (BACKOFF_BASE_MS shl (attempt - 1).coerceIn(0, 10)).coerceAtMost(BACKOFF_MAX_MS)
    }

    private val tabs = ConcurrentHashMap<String, TerminalTab>()
    private val networkChanges = AtomicInteger(0)
    private val signInLock = Any()
    private var signInUnderWay: Deferred<Boolean>? = null
    private val queue = TerminalEventQueue(scope, eventDispatcher ?: scope.ownDispatcher())
    private val access = Access()

    override val events: Flow<TerminalEvent> = queue.events

    override fun lastState(tabId: String): TerminalEvent.StateChanged? = tabs[tabId]?.shown

    /** The work runs in the transport's own scope: a window that closes now must not leave the tab connecting. */
    override suspend fun connect(config: TerminalSessionConfig) =
        tabs.computeIfAbsent(config.tabId) { TerminalTab(it, access) }.connect(config).join()

    override suspend fun reconnect(tabId: String) {
        tabs[tabId]?.reconnect()?.join()
    }

    override suspend fun signInAgain() = tabs.values.forEach { it.signInAgain() }

    /** Reopens tabs that rested because the key was locked, once another screen unlocked it. */
    internal fun reopenLocked() = tabs.values.forEach { it.signInAgain(alreadyUnlocked = true) }

    override suspend fun sendInput(tabId: String, data: String) {
        trySendInput(tabId, data)
    }

    override suspend fun trySendInput(tabId: String, data: String): Boolean = tabs[tabId]?.line?.type(data) ?: false

    override suspend fun resize(tabId: String, cols: Int, rows: Int) {
        val tab = tabs[tabId] ?: return
        val size = TerminalSize(cols = cols.coerceAtLeast(1), rows = rows.coerceAtLeast(1))
        tab.size = size
        tab.line?.send(resizeFrame(size))
    }

    override suspend fun attachTmux(tabId: String, session: String) {
        tabs[tabId]?.line?.send(attachTmuxFrame(session))
    }

    override suspend fun detachTmux(tabId: String) {
        tabs[tabId]?.line?.send(detachTmuxFrame())
    }

    override suspend fun disconnect(tabId: String) = (tabs.remove(tabId) ?: TerminalTab(tabId, access)).close()

    override suspend fun disconnectAll() {
        for (tabId in tabs.keys.toList()) {
            disconnect(tabId)
        }
    }

    override fun onNetworkChanged() {
        networkChanges.incrementAndGet()
        tabs.values.forEach { it.networkChanged() }
    }

    fun resolveEndpointUrl(target: TerminalTarget): String = webSocketBase(baseUrlProvider()) + when (target) {
        is TerminalTarget.SshHost -> SSH_WS_PATH
        is TerminalTarget.DockerConsole -> DOCKER_CONSOLE_WS_PATH
    }

    private suspend fun requestTicket(tabId: String): TicketAnswer = try {
        val ticket = termixApi.createWsTicket().ticket.trim()
        if (ticket.isEmpty()) {
            Log.w(TERMINAL_LOG_TAG, "Termix gave an empty ws-ticket for tab=$tabId")
            TicketAnswer.None(TerminalEnd(Ending.LOST, "Termix gave no ticket for the terminal", BY_HELIX))
        } else {
            TicketAnswer.Ticket(ticket)
        }
    } catch (e: TermixApiException.DataExpired) {
        TicketAnswer.None(TerminalEnd(Ending.LOCKED, e.message))
    } catch (e: Exception) {
        // A time limit inside the call is a failure too. Only a transport that stops ends here without a word.
        currentCoroutineContext().ensureActive()
        TicketAnswer.None(endOfFailure(tabId, e, status = null))
    }

    /** A sign-in that fails while the network changes under it says nothing about the user, so it runs once more. */
    private suspend fun unlock(signIn: suspend () -> Boolean): Boolean = withTimeoutOrNull(SIGN_IN_WAIT_MS) {
        var unlocked: Boolean
        do {
            val before = networkChanges.get()
            unlocked = try {
                signIn()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.w(TERMINAL_LOG_TAG, "The sign-in for the terminal failed", e)
                false
            }
        } while (!unlocked && before != networkChanges.get())
        unlocked
    } ?: false

    /** One sign-in serves every tab that waits for it. */
    private fun sharedSignIn(signIn: suspend () -> Boolean): Deferred<Boolean> = synchronized(signInLock) {
        signInUnderWay?.takeIf { it.isActive } ?: scope.async { unlock(signIn) }.also { signInUnderWay = it }
    }

    private inner class Access : TerminalAccess {
        override val scope get() = this@TermixWebSocketTerminalTransport.scope
        override val json get() = this@TermixWebSocketTerminalTransport.json
        override val queue get() = this@TermixWebSocketTerminalTransport.queue
        override val canSignIn get() = onDataExpiredReauth != null

        override fun nowMs(): Long = clockMs()

        override suspend fun ticket(tabId: String): TicketAnswer = requestTicket(tabId)

        override fun open(target: TerminalTarget, ticket: String, listener: WebSocketListener): WebSocket {
            val request = Request.Builder()
                .url(resolveEndpointUrl(target))
                .header("Sec-WebSocket-Protocol", "$SUBPROTOCOL_PREFIX$ticket")
                .build()
            return client.newWebSocket(request, listener)
        }

        override suspend fun signIn(): Boolean = onDataExpiredReauth?.let { sharedSignIn(it).await() } ?: false
    }
}

private fun CoroutineScope.ownDispatcher(): CoroutineDispatcher =
    (coroutineContext[ContinuationInterceptor] as? CoroutineDispatcher)?.takeIf { it !== Dispatchers.IO }
        ?: Dispatchers.Default

private fun webSocketBase(baseUrl: String): String {
    val base = baseUrl.trim().trimEnd('/')
    return when {
        base.startsWith("https://", ignoreCase = true) -> "wss://" + base.substring("https://".length)
        base.startsWith("http://", ignoreCase = true) -> "ws://" + base.substring("http://".length)
        else -> base
    }
}
