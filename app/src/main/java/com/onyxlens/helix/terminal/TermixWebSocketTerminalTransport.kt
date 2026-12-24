package com.onyxlens.helix.terminal

import android.util.Log
import com.onyxlens.helix.api.DefaultTermixJson
import com.onyxlens.helix.api.termixNetworkMessage
import com.onyxlens.helix.core.api.TermixApi
import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalSize
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.core.terminal.TerminalTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor

/**
 * Termix v26.11.2 WebSocket transport for SSH terminals (`/plugin-ws/ssh-terminal/terminal`)
 * and Docker container interactive consoles (`/plugin-ws/docker/console`).
 *
 * Handshake authentication:
 * 1. Mints a 60s single-use ticket via [TermixApi.createWsTicket] (`POST /users/ws-ticket`).
 * 2. Connects with `Sec-WebSocket-Protocol: termix.jwt.<ticket>`.
 * 3. Sends initial `connectToHost` (SSH) or `connect` (Docker console) frame on open.
 * 4. Maps close code `1008` or `DATA_EXPIRED` payloads to [TerminalEvent.DataExpired].
 *
 * A tab is Connected once its shell runs, not when the socket opens. A login that was refused, or that asks for
 * something Helix cannot give, is never tried again by itself.
 */
class TermixWebSocketTerminalTransport(
    private val client: WebSocket.Factory,
    private val termixApi: TermixApi,
    private val baseUrlProvider: () -> String,
    private val json: Json = DefaultTermixJson,
    private val onDataExpiredReauth: (suspend () -> Boolean)? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val parseDispatcher: CoroutineDispatcher? = null,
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
        const val WS_CLOSE_DATA_EXPIRED = AuthError.WS_CLOSE_DATA_EXPIRED
        const val MAX_RECONNECT_ATTEMPTS = 6
        const val REAUTH_MIN_INTERVAL_MS = 60_000L

        /** How long a host may take to give a shell. Termix itself gives up on the SSH connection after 65 s. */
        const val SHELL_WAIT_MS = 90_000L

        /** A shell that ran this long ends the count of tries, so one that breaks at once cannot go on for ever. */
        const val STABLE_SHELL_MS = 10_000L

        /** What the Docker console sends in an `error` frame while the key is locked (Plugin-Docker 1.5.0). */
        private const val KEY_LOCKED_MESSAGE = "Session expired - please log in again"
        private const val LOG_TAG = "TermixWsTransport"
        private const val EVENT_BUFFER_CAPACITY = 1024
        private const val HTTP_UNAUTHORIZED = 401
        private const val BACKOFF_BASE_MS = 1_000L
        private const val BACKOFF_MAX_MS = 30_000L

        /** 1 s, 2 s, 4 s ... capped at 30 s. [attempt] is 1-based. */
        fun backoffDelayMs(attempt: Int): Long =
            (BACKOFF_BASE_MS shl (attempt - 1).coerceIn(0, 10)).coerceAtMost(BACKOFF_MAX_MS)
    }

    private val sessions = ConcurrentHashMap<String, ActiveSocketSession>()
    private val activeConfigs = ConcurrentHashMap<String, TerminalSessionConfig>()
    private val tabGenerations = ConcurrentHashMap<String, AtomicLong>()
    private val retryJobs = ConcurrentHashMap<String, Job>()
    private val reconnectAttempts = ConcurrentHashMap<String, Int>()
    private val lastReauthAtMs = ConcurrentHashMap<String, Long>()
    private val lastSizes = ConcurrentHashMap<String, TerminalSize>()
    private val lastStates = ConcurrentHashMap<String, TerminalEvent.StateChanged>()

    /** Tabs that had a shell, so that "lost" is only said of a connection that was there. */
    private val tabsWithShell: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val reauthLock = Any()
    private var reauthInFlight: Deferred<Boolean>? = null
    private val incomingFrames = Channel<IncomingFrame>(Channel.UNLIMITED)

    private val _events = MutableSharedFlow<TerminalEvent>(
        replay = 0,
        extraBufferCapacity = EVENT_BUFFER_CAPACITY,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    override val events: Flow<TerminalEvent> = _events.asSharedFlow()

    init {
        scope.launch(parseDispatcher ?: scope.frameDispatcher()) {
            for (frame in incomingFrames) {
                val session = frame.session
                if (!isSessionCurrentForDrain(session)) {
                    session.markFrameFinished(discardEndAction = true)
                    continue
                }
                try {
                    when (frame) {
                        is IncomingFrame.Text ->
                            handleIncomingMessage(session, frame.text)
                        is IncomingFrame.Binary -> {
                            val decoded = session.utf8Decoder.decode(frame.bytes)
                            if (decoded.isNotEmpty()) {
                                handleIncomingMessage(session, decoded)
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Failed to process terminal frame for tab=${session.config.tabId}", e)
                } finally {
                    val pendingEnd = session.markFrameFinished(
                        discardEndAction = !isSessionCurrentForDrain(session),
                    )
                    pendingEnd?.invoke()
                }
            }
        }
    }

    private fun closeAndDiscardSession(tabId: String, reason: String) {
        sessions.remove(tabId)?.let { old ->
            old.discard()
            old.webSocket.close(WS_CLOSE_NORMAL, reason)
        }
    }

    private fun nextTabGeneration(tabId: String): Long =
        tabGenerations.computeIfAbsent(tabId) { AtomicLong(0L) }.incrementAndGet()

    private fun currentTabGeneration(tabId: String): Long =
        tabGenerations[tabId]?.get() ?: 0L

    private fun isSessionCurrentForDrain(session: ActiveSocketSession): Boolean {
        val tabId = session.config.tabId
        val live = sessions[tabId]
        return !session.discarded &&
            currentTabGeneration(tabId) == session.generation &&
            (live == null || live.webSocket === session.webSocket)
    }

    override fun lastState(tabId: String): TerminalEvent.StateChanged? = lastStates[tabId]

    private fun emitLifecycleEvent(event: TerminalEvent) {
        if (event is TerminalEvent.StateChanged) lastStates[event.tabId] = event
        if (!_events.tryEmit(event)) {
            scope.launch { _events.emit(event) }
        }
    }

    private fun emitState(
        tabId: String,
        state: TerminalConnectionState,
        message: String? = null,
        problem: TerminalProblem? = null,
        attempt: Int = 0,
    ) = emitLifecycleEvent(TerminalEvent.StateChanged(tabId, state, null, message, problem, attempt))

    /** For the frames of one socket, which must stay in order. */
    private suspend fun emitInOrder(event: TerminalEvent.StateChanged) {
        lastStates[event.tabId] = event
        _events.emit(event)
    }

    override suspend fun connect(config: TerminalSessionConfig) {
        val tabId = config.tabId
        // A new connect() supersedes any pending auto-reconnect for this tab
        cancelRetry(tabId)
        reconnectAttempts.remove(tabId)
        activeConfigs[tabId] = config
        lastSizes[tabId] = config.size
        val generation = nextTabGeneration(tabId)
        // Close any existing socket for this tabId first (it becomes stale and stays silent)
        closeAndDiscardSession(tabId, "Reconnecting")

        emitState(tabId, TerminalConnectionState.Connecting)

        // In the transport's own scope: a window that closes now must not leave the tab connecting for ever.
        scope.launch {
            when (val result = openSocket(config, generation)) {
                is OpenResult.Opened -> Unit
                is OpenResult.Expired -> handleDataExpired(config, result.code, result.reason)
                is OpenResult.Failed -> emitError(tabId, result.message, result.cause)
            }
        }.join()
    }

    override suspend fun reconnect(tabId: String) {
        val config = activeConfigs[tabId] ?: return
        val last = lastStates[tabId]
        val busy = last?.state == TerminalConnectionState.Connecting ||
            (last?.state == TerminalConnectionState.Connected && sessions.containsKey(tabId)) ||
            last?.problem == TerminalProblem.SIGNING_IN
        if (!busy) connect(config.copy(size = lastSizes[tabId] ?: config.size))
    }

    override suspend fun signInAgain() {
        val locked = lastStates.filterValues { it.state == TerminalConnectionState.DataExpired }
        for ((tabId, last) in locked) {
            val config = activeConfigs[tabId] ?: continue
            val reason = last.message ?: AuthError.CODE_DATA_EXPIRED
            signInThenOpen(config, WS_CLOSE_DATA_EXPIRED, reason, askedFor = true)
        }
    }

    private fun connectionProblem(tabId: String): TerminalProblem =
        if (tabId in tabsWithShell) TerminalProblem.LOST else TerminalProblem.NO_CONNECTION

    /** Also printed in the tab, because that is where the user looks. Retries stay quiet until the last one. */
    private fun emitError(
        tabId: String,
        message: String,
        cause: Throwable? = null,
        problem: TerminalProblem = connectionProblem(tabId),
    ) {
        if (!reconnectAttempts.containsKey(tabId)) {
            emitLifecycleEvent(TerminalEvent.Output(tabId = tabId, data = "\r\n[Helix] $message\r\n"))
        }
        emitLifecycleEvent(TerminalEvent.Error(tabId = tabId, message = message, cause = cause))
        emitState(tabId, TerminalConnectionState.Error, message = message, problem = problem)
    }

    /** A failure that comes after the tab closed or connected again belongs to nobody, so it is not reported. */
    private suspend fun openSocket(config: TerminalSessionConfig, expectedGeneration: Long): OpenResult {
        val result = requestSocket(config, expectedGeneration)
        return if (currentTabGeneration(config.tabId) == expectedGeneration) result else OpenResult.Opened
    }

    /** Mints a fresh ws-ticket (they expire after 60 s) and opens + registers a new socket. */
    private suspend fun requestSocket(config: TerminalSessionConfig, expectedGeneration: Long): OpenResult {
        val tabId = config.tabId
        val wsTicket = try {
            termixApi.createWsTicket()
        } catch (e: TermixApiException.DataExpired) {
            return OpenResult.Expired(e.wsCloseCode ?: WS_CLOSE_DATA_EXPIRED, e.message)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return OpenResult.Failed(failureMessage(tabId, e, status = null), e)
        }

        val ticketValue = wsTicket.ticket.trim()
        if (ticketValue.isEmpty()) {
            Log.w(LOG_TAG, "Termix gave an empty ws-ticket for tab=$tabId")
            return OpenResult.Failed("Termix gave no ticket for the terminal", null)
        }

        if (currentTabGeneration(tabId) != expectedGeneration) {
            return OpenResult.Opened
        }

        val wsUrl = resolveEndpointUrl(config.target)
        val request = Request.Builder()
            .url(wsUrl)
            .header("Sec-WebSocket-Protocol", "$SUBPROTOCOL_PREFIX$ticketValue")
            .build()

        // Callbacks synchronize on [lock] so none can run before the session is registered.
        val lock = Any()
        val listener = createListener(config, lock)
        synchronized(lock) {
            if (currentTabGeneration(tabId) != expectedGeneration) {
                return OpenResult.Opened
            }
            val webSocket = client.newWebSocket(request, listener)
            val session = ActiveSocketSession(
                config = config,
                webSocket = webSocket,
                generation = expectedGeneration,
            )
            sessions.put(tabId, session)?.let { prev ->
                if (prev.webSocket !== webSocket) {
                    prev.discard()
                    prev.webSocket.close(WS_CLOSE_NORMAL, "Superseded")
                }
            }
        }
        return OpenResult.Opened
    }

    private fun cancelRetry(tabId: String) {
        retryJobs.remove(tabId)?.cancel()
    }

    /** Schedules one reconnect attempt with exponential backoff (1 s, 2 s, 4 s ... max 30 s, max 6). */
    private fun scheduleReconnect(config: TerminalSessionConfig, reason: String) {
        val tabId = config.tabId
        val attempt = reconnectAttempts.merge(tabId, 1) { old, one -> old + one } ?: 1
        if (attempt > MAX_RECONNECT_ATTEMPTS) {
            reconnectAttempts.remove(tabId)
            // The last thing in the tab, so it says why as well.
            emitError(tabId, "Reconnect failed after $MAX_RECONNECT_ATTEMPTS attempts. $reason")
            return
        }
        emitState(tabId, TerminalConnectionState.Reconnecting, reason, connectionProblem(tabId), attempt)
        val expectedGeneration = currentTabGeneration(tabId)
        val job = scope.launch {
            delay(backoffDelayMs(attempt))
            if (currentTabGeneration(tabId) != expectedGeneration) return@launch
            // SSH targets re-attach to tmux via tmuxAttachSession in the initial handshake frame.
            val reconnectConfig = config.copy(size = lastSizes[tabId] ?: config.size)
            when (val result = openSocket(reconnectConfig, expectedGeneration)) {
                is OpenResult.Opened -> Unit
                is OpenResult.Expired -> handleDataExpired(reconnectConfig, result.code, result.reason)
                is OpenResult.Failed -> scheduleReconnect(reconnectConfig, result.message)
            }
        }
        retryJobs.put(tabId, job)?.cancel()
    }

    /** Signs in once by itself. After that the tab stays locked until the user signs in. */
    private fun handleDataExpired(config: TerminalSessionConfig, code: Int, reason: String) {
        val tabId = config.tabId
        val last = lastReauthAtMs[tabId]
        if (onDataExpiredReauth == null || (last != null && clockMs() - last < REAUTH_MIN_INTERVAL_MS)) {
            emitDataExpired(tabId, code, reason)
        } else {
            signInThenOpen(config, code, reason, askedFor = false)
        }
    }

    private fun signInThenOpen(config: TerminalSessionConfig, code: Int, reason: String, askedFor: Boolean) {
        val tabId = config.tabId
        val reauth = onDataExpiredReauth
        val stillLocked = TerminalProblem.SIGN_IN_FAILED.takeIf { askedFor }
        if (reauth == null) {
            emitDataExpired(tabId, code, reason, stillLocked)
            return
        }
        lastReauthAtMs[tabId] = clockMs()
        cancelRetry(tabId)
        val expectedGeneration = currentTabGeneration(tabId)
        closeAndDiscardSession(tabId, "Re-authenticating")
        emitState(tabId, TerminalConnectionState.Reconnecting, problem = TerminalProblem.SIGNING_IN)
        val job = scope.launch {
            val ok = try {
                reauthSingleFlight(reauth).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (currentTabGeneration(tabId) != expectedGeneration) return@launch
            if (!ok) {
                emitDataExpired(tabId, code, reason, stillLocked)
                return@launch
            }
            emitState(tabId, TerminalConnectionState.Connecting)
            val reconnectConfig = config.copy(size = lastSizes[tabId] ?: config.size)
            when (val result = openSocket(reconnectConfig, expectedGeneration)) {
                is OpenResult.Opened -> Unit
                is OpenResult.Expired -> emitDataExpired(tabId, result.code, result.reason, stillLocked)
                is OpenResult.Failed -> scheduleReconnect(reconnectConfig, result.message)
            }
        }
        retryJobs.put(tabId, job)?.cancel()
    }

    /** Runs [reauth] once; concurrent callers (other tabs) await the same in-flight attempt. */
    private fun reauthSingleFlight(reauth: suspend () -> Boolean): Deferred<Boolean> =
        synchronized(reauthLock) {
            reauthInFlight?.takeIf { it.isActive } ?: scope.async { reauth() }.also { reauthInFlight = it }
        }

    private fun send(session: ActiveSocketSession, frame: JsonObject): Boolean =
        session.webSocket.send(json.encodeToString(JsonObject.serializer(), frame))

    override suspend fun sendInput(tabId: String, data: String) {
        trySendInput(tabId, data)
    }

    override suspend fun trySendInput(tabId: String, data: String): Boolean =
        sessions[tabId]?.let { send(it, inputFrame(data)) } ?: false

    override suspend fun resize(tabId: String, cols: Int, rows: Int) {
        val size = TerminalSize(cols = cols.coerceAtLeast(1), rows = rows.coerceAtLeast(1))
        // Kept without a socket too: the next connect frame carries it.
        if (activeConfigs.containsKey(tabId)) lastSizes[tabId] = size
        sessions[tabId]?.let { send(it, resizeFrame(size)) }
    }

    override suspend fun attachTmux(tabId: String, session: String) {
        sessions[tabId]?.let { send(it, attachTmuxFrame(session)) }
    }

    override suspend fun detachTmux(tabId: String) {
        sessions[tabId]?.let { send(it, detachTmuxFrame()) }
    }

    suspend fun attachSession(
        tabId: String,
        sessionId: String,
        size: TerminalSize = TerminalSize(),
    ) {
        sessions[tabId]?.let { send(it, attachSessionFrame(sessionId, size)) }
    }

    suspend fun sendPing(tabId: String) {
        sessions[tabId]?.let { send(it, plainFrame("ping")) }
    }

    override suspend fun disconnect(tabId: String) {
        cancelRetry(tabId)
        reconnectAttempts.remove(tabId)
        activeConfigs.remove(tabId)
        lastSizes.remove(tabId)
        nextTabGeneration(tabId)
        closeAndDiscardSession(tabId, "Client disconnected")
        emitState(tabId, TerminalConnectionState.Disconnected)
        lastStates.remove(tabId)
        tabsWithShell.remove(tabId)
    }

    override suspend fun disconnectAll() {
        val keys = (sessions.keys + retryJobs.keys + activeConfigs.keys).toSet()
        for (tabId in keys) {
            disconnect(tabId)
        }
    }

    override fun onNetworkChanged() {
        val tabIds = (sessions.keys + retryJobs.entries.filter { it.value.isActive }.map { it.key }).toSet()
        for (tabId in tabIds) {
            if (sessions[tabId]?.let(::endWithoutRetry) != true) openOnNewNetwork(tabId)
        }
    }

    private fun openOnNewNetwork(tabId: String) {
        val baseConfig = sessions[tabId]?.config ?: activeConfigs[tabId] ?: return
        val reconnectConfig = baseConfig.copy(size = lastSizes[tabId] ?: baseConfig.size)
        cancelRetry(tabId)
        reconnectAttempts.remove(tabId)
        val generation = nextTabGeneration(tabId)
        sessions.remove(tabId)?.let { old ->
            old.discard()
            old.webSocket.close(WS_CLOSE_NORMAL, "Network changed")
            old.webSocket.cancel()
        }
        emitState(tabId, TerminalConnectionState.Reconnecting, "The network changed", connectionProblem(tabId))
        val job = scope.launch {
            if (currentTabGeneration(tabId) != generation) return@launch
            when (val result = openSocket(reconnectConfig, generation)) {
                is OpenResult.Opened -> Unit
                is OpenResult.Expired -> handleDataExpired(reconnectConfig, result.code, result.reason)
                is OpenResult.Failed -> scheduleReconnect(reconnectConfig, result.message)
            }
        }
        retryJobs.put(tabId, job)?.cancel()
    }

    /** A refused login or a shell that ended has nothing to bring back. True when [session] is such a one. */
    private fun endWithoutRetry(session: ActiveSocketSession): Boolean {
        val refusal = session.refusal
        if (refusal == null && !session.shellEnded) return false
        val tabId = session.config.tabId
        closeAndDiscardSession(tabId, "Not in use")
        refusal?.let { emitRefused(tabId, it) }
        return true
    }

    private fun emitRefused(tabId: String, message: String) {
        reconnectAttempts.remove(tabId)
        emitState(tabId, TerminalConnectionState.Error, message = message, problem = TerminalProblem.REFUSED)
    }

    /** A host that takes the connection and then says nothing. The login may have been tried, so no repeat. */
    private fun watchForShell(session: ActiveSocketSession) {
        val tabId = session.config.tabId
        scope.launch {
            delay(SHELL_WAIT_MS)
            if (sessions[tabId] !== session || !session.giveUpWaiting()) return@launch
            closeAndDiscardSession(tabId, "No answer")
            reconnectAttempts.remove(tabId)
            val seconds = TimeUnit.MILLISECONDS.toSeconds(SHELL_WAIT_MS)
            emitError(tabId, "No shell after $seconds seconds", problem = TerminalProblem.NO_ANSWER)
        }
    }

    fun resolveEndpointUrl(target: TerminalTarget): String = webSocketBase(baseUrlProvider()) + when (target) {
        is TerminalTarget.SshHost -> SSH_WS_PATH
        is TerminalTarget.DockerConsole -> DOCKER_CONSOLE_WS_PATH
    }

    fun buildInitialHandshakeFrame(config: TerminalSessionConfig): String =
        buildHandshakeJson(config, json)

    /**
     * Every callback acts only if its socket is still the registered one for the tab; stale sockets
     * (replaced by connect() or closed by disconnect()) emit nothing. Close/failure is handled once.
     */
    private fun createListener(config: TerminalSessionConfig, lock: Any): WebSocketListener {
        val tabId = config.tabId
        val ended = AtomicBoolean(false)

        /** Claims the single end-of-life handling for this socket; null if stale or already handled. */
        fun claimEnd(webSocket: WebSocket): ActiveSocketSession? {
            val session = sessions[tabId]?.takeIf { it.webSocket === webSocket }
            return if (
                session != null &&
                ended.compareAndSet(false, true) &&
                sessions.remove(tabId, session)
            ) {
                session
            } else {
                null
            }
        }

        fun runOrDeferEnd(session: ActiveSocketSession, action: () -> Unit) {
            if (session.deferOrRunEnd(action)) {
                action()
            }
        }

        fun enqueueFrame(webSocket: WebSocket, buildFrame: (ActiveSocketSession) -> IncomingFrame) {
            synchronized(lock) {
                val session = sessions[tabId] ?: return
                if (session.webSocket !== webSocket) return
                session.markFrameEnqueued()
                if (!incomingFrames.trySend(buildFrame(session)).isSuccess) {
                    session.markFrameFinished(discardEndAction = true)
                }
            }
        }

        return object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(lock) {
                    val session = sessions[tabId]?.takeIf { it.webSocket === webSocket } ?: return
                    webSocket.send(
                        buildInitialHandshakeFrame(config.copy(size = lastSizes[tabId] ?: config.size))
                    )
                    watchForShell(session)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                enqueueFrame(webSocket) { session -> IncomingFrame.Text(session, webSocket, text) }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                enqueueFrame(webSocket) { session ->
                    IncomingFrame.Binary(session, webSocket, bytes.toByteArray())
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                synchronized(lock) {
                    claimEnd(webSocket)?.let { session ->
                        runOrDeferEnd(session) { handleClose(session, code, reason) }
                    }
                }
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                synchronized(lock) {
                    claimEnd(webSocket)?.let { session ->
                        runOrDeferEnd(session) { handleClose(session, code, reason) }
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                synchronized(lock) {
                    val session = claimEnd(webSocket) ?: return
                    val bodyOrReason = t.message.orEmpty()
                    val responseCode = response?.code
                    runOrDeferEnd(session) {
                        handleFailureEnd(session, t, bodyOrReason, responseCode)
                    }
                }
            }
        }
    }

    /** The tries count on until a shell has run for a while. */
    private fun endCountIfStable(session: ActiveSocketSession) {
        val upAt = session.shellUpAtMs ?: return
        if (clockMs() - upAt >= STABLE_SHELL_MS) reconnectAttempts.remove(session.config.tabId)
    }

    private fun handleFailureEnd(
        session: ActiveSocketSession,
        t: Throwable,
        bodyOrReason: String,
        responseCode: Int?,
    ) {
        val config = session.config
        val tabId = config.tabId
        val refusal = session.refusal
        endCountIfStable(session)
        if (responseCode == HTTP_UNAUTHORIZED || AuthError.isDataExpiredBody(bodyOrReason)) {
            handleDataExpired(
                config = config,
                code = WS_CLOSE_DATA_EXPIRED,
                reason = bodyOrReason.ifBlank { AuthError.CODE_DATA_EXPIRED },
            )
        } else if (refusal != null) {
            emitRefused(tabId, refusal)
        } else {
            val message = failureMessage(tabId, t, responseCode)
            emitError(tabId, message, t)
            scheduleReconnect(config, message)
        }
    }

    private suspend fun handleIncomingMessage(session: ActiveSocketSession, text: String) {
        val tabId = session.config.tabId
        val trimmed = text.trim()
        if (!trimmed.startsWith("{")) {
            emitOutput(session, text)
            return
        }

        try {
            val obj = json.parseToJsonElement(trimmed).jsonObject
            handleJsonMessage(session, trimmed, obj)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Failed to handle terminal JSON frame for tab=$tabId; emitting raw text", e)
            _events.emit(TerminalEvent.Output(tabId = tabId, data = text))
        }
    }

    private suspend fun handleJsonMessage(session: ActiveSocketSession, trimmed: String, obj: JsonObject) {
        when (val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()) {
            "ping" -> send(session, plainFrame("pong"))
            "pong" -> Unit
            "output", "data", "stdout", "stderr", "terminalData" -> emitOutput(session, extractOutputData(obj))
            "connected", "ready", "sessionCreated", "attached" -> {
                if (session.confirmShell(clockMs())) emitConnected(session, frameSessionId(obj))
            }
            "error" -> handleErrorFrame(session, trimmed, obj)
            "password_required" -> handlePrompt(session, type, TerminalProblem.PASSWORD_WANTED, obj)
            "passphrase_required" -> handlePrompt(session, type, TerminalProblem.PASSPHRASE_WANTED, obj)
            "totp_required", "totp_retry" -> handlePrompt(session, type, TerminalProblem.CODE_WANTED, obj)
            "auth_method_not_available" ->
                handlePrompt(session, type, TerminalProblem.LOGIN_METHOD_REFUSED, obj)
            "disconnected", "exit", "closed" -> handleShellEnd(session, frameMessage(obj))
            else -> (obj["data"] as? JsonPrimitive)?.contentOrNull?.let { emitOutput(session, it) }
        }
    }

    /** Not every server says that the shell runs, but only a shell sends output. */
    private suspend fun emitOutput(session: ActiveSocketSession, data: String) {
        if (session.shellSeems(clockMs())) emitConnected(session, sessionId = null)
        _events.emit(TerminalEvent.Output(tabId = session.config.tabId, data = data))
    }

    private suspend fun emitConnected(session: ActiveSocketSession, sessionId: String?) {
        val tabId = session.config.tabId
        tabsWithShell += tabId
        emitInOrder(
            TerminalEvent.StateChanged(
                tabId = tabId,
                state = TerminalConnectionState.Connected,
                sessionId = sessionId,
            )
        )
    }

    private suspend fun handleShellEnd(session: ActiveSocketSession, message: String?) {
        if (session.refusal != null) return
        session.shellEnded = true
        emitInOrder(
            TerminalEvent.StateChanged(
                tabId = session.config.tabId,
                state = TerminalConnectionState.Disconnected,
                message = message,
                problem = TerminalProblem.ENDED,
            )
        )
    }

    private suspend fun handleErrorFrame(session: ActiveSocketSession, trimmed: String, obj: JsonObject) {
        val tabId = session.config.tabId
        val errorMsg = frameErrorText(obj) ?: trimmed
        val locked = errorMsg == KEY_LOCKED_MESSAGE || AuthError.isDataExpiredBody(errorMsg) ||
            AuthError.isDataExpiredBody(frameErrorCode(obj))
        if (locked) {
            handleDataExpired(session.config, WS_CLOSE_DATA_EXPIRED, errorMsg)
            return
        }
        // Also print it in the tab: it is part of what happened there.
        _events.emit(TerminalEvent.Output(tabId = tabId, data = "\r\n[Termix] $errorMsg\r\n"))
        _events.emit(TerminalEvent.Error(tabId = tabId, message = errorMsg))
        if (session.refuse(errorMsg)) emitRefused(tabId, errorMsg)
    }

    /** Helix cannot answer these, so the connection ends here and is not made again by itself. */
    private suspend fun handlePrompt(
        session: ActiveSocketSession,
        type: String,
        problem: TerminalProblem,
        obj: JsonObject,
    ) {
        val tabId = session.config.tabId
        val msg = "Host asks for $type" + (frameMessage(obj)?.let { ": $it" } ?: "") +
            ". Helix cannot answer interactive SSH prompts; give this host key or stored-password auth in Termix."
        _events.emit(TerminalEvent.Output(tabId = tabId, data = "\r\n[Termix] $msg\r\n"))
        _events.emit(TerminalEvent.Error(tabId = tabId, message = msg))
        if (session.shellConfirmed) return
        reconnectAttempts.remove(tabId)
        closeAndDiscardSession(tabId, "Login needs an answer")
        emitInOrder(
            TerminalEvent.StateChanged(
                tabId = tabId,
                state = TerminalConnectionState.Error,
                message = msg,
                problem = problem,
            )
        )
    }

    private fun handleClose(session: ActiveSocketSession, code: Int, reason: String) {
        val config = session.config
        val tabId = config.tabId
        val refusal = session.refusal
        endCountIfStable(session)
        Log.w(LOG_TAG, "Termix closed tab=$tabId with $code \"$reason\"")
        if (code == WS_CLOSE_DATA_EXPIRED || AuthError.isDataExpiredBody(reason)) {
            handleDataExpired(
                config = config,
                code = code,
                reason = reason.ifBlank { AuthError.CODE_DATA_EXPIRED },
            )
        } else if (refusal != null) {
            emitRefused(tabId, refusal)
        } else {
            emitState(tabId, TerminalConnectionState.Disconnected, reason.ifBlank { null }, connectionProblem(tabId))
            // Reconnect on any server-side close, including a clean 1000 (owner decision 2026-11-22).
            // A user disconnect() removes the session first, so claimEnd() skips this path and it stays final.
            scheduleReconnect(config, reason.ifBlank { "Termix closed the connection" })
        }
    }

    private fun emitDataExpired(
        tabId: String,
        closeCode: Int,
        reason: String,
        problem: TerminalProblem? = null,
    ) {
        reconnectAttempts.remove(tabId)
        closeAndDiscardSession(tabId, "Key locked")
        emitLifecycleEvent(
            TerminalEvent.DataExpired(
                tabId = tabId,
                closeCode = closeCode,
                reason = reason,
            )
        )
        emitState(tabId, TerminalConnectionState.DataExpired, message = reason, problem = problem)
    }
}

private class ActiveSocketSession(
    val config: TerminalSessionConfig,
    val webSocket: WebSocket,
    val generation: Long,
    val utf8Decoder: IncrementalUtf8Decoder = IncrementalUtf8Decoder(),
) {
    @Volatile
    var discarded: Boolean = false
        private set

    /** Since when a shell runs. Null until then. */
    @Volatile
    var shellUpAtMs: Long? = null
        private set

    /** The server said so. Output alone can also be a login banner. */
    @Volatile
    var shellConfirmed: Boolean = false
        private set

    /** What Termix said instead of giving a shell. A login may have been refused, so nothing repeats it. */
    @Volatile
    var refusal: String? = null
        private set

    @Volatile
    var shellEnded: Boolean = false

    private var inFlightFrames: Int = 0
    private var deferredEndAction: (() -> Unit)? = null

    @Synchronized
    fun confirmShell(nowMs: Long): Boolean {
        if (discarded) return false
        shellConfirmed = true
        refusal = null
        if (shellUpAtMs == null) shellUpAtMs = nowMs
        return true
    }

    /** True for the first output that looks like a shell. */
    @Synchronized
    fun shellSeems(nowMs: Long): Boolean {
        if (discarded || shellUpAtMs != null || refusal != null) return false
        shellUpAtMs = nowMs
        return true
    }

    /** True when there is no shell to go on with. With only a banner seen, the close that follows decides. */
    @Synchronized
    fun refuse(message: String): Boolean {
        if (!shellConfirmed) refusal = message
        return shellUpAtMs == null
    }

    /** True when nothing has answered. A shell that comes after that is too late. */
    @Synchronized
    fun giveUpWaiting(): Boolean {
        val answered = shellUpAtMs != null || refusal != null || shellEnded
        if (answered || discarded) return false
        discarded = true
        return true
    }

    @Synchronized
    fun markFrameEnqueued() {
        inFlightFrames++
    }

    @Synchronized
    fun deferOrRunEnd(action: () -> Unit): Boolean {
        if (inFlightFrames == 0) return true
        deferredEndAction = action
        return false
    }

    @Synchronized
    fun markFrameFinished(discardEndAction: Boolean): (() -> Unit)? {
        if (inFlightFrames > 0) {
            inFlightFrames--
        }
        val result = if (discardEndAction || discarded) {
            deferredEndAction = null
            null
        } else if (inFlightFrames == 0) {
            deferredEndAction.also { deferredEndAction = null }
        } else {
            null
        }
        return result
    }

    @Synchronized
    fun discard() {
        discarded = true
        deferredEndAction = null
    }
}

private sealed interface IncomingFrame {
    val session: ActiveSocketSession
    val webSocket: WebSocket

    data class Text(
        override val session: ActiveSocketSession,
        override val webSocket: WebSocket,
        val text: String,
    ) : IncomingFrame

    data class Binary(
        override val session: ActiveSocketSession,
        override val webSocket: WebSocket,
        val bytes: ByteArray,
    ) : IncomingFrame
}

private sealed interface OpenResult {
    object Opened : OpenResult
    data class Expired(val code: Int, val reason: String) : OpenResult
    data class Failed(val message: String, val cause: Throwable?) : OpenResult
}

private fun CoroutineScope.frameDispatcher(): CoroutineDispatcher =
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

/** What the user reads. The error itself, which can name the server, goes to the device log only. */
private fun failureMessage(tabId: String, error: Throwable, status: Int?): String {
    Log.w("TermixWsTransport", "Terminal connection failed for tab=$tabId, HTTP ${status ?: "none"}", error)
    val refused = status != null && status != HTTP_SWITCHING_PROTOCOLS
    return when {
        refused -> "Termix answered with HTTP $status"
        // These already have words for the user.
        error is TermixApiException -> error.message
        else -> null
    } ?: termixNetworkMessage(error)
}

private const val HTTP_SWITCHING_PROTOCOLS = 101
