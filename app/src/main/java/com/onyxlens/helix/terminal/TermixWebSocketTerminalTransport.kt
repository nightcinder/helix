package com.onyxlens.helix.terminal

import android.util.Log
import com.onyxlens.helix.api.DefaultTermixJson
import com.onyxlens.helix.api.termixNetworkMessage
import com.onyxlens.helix.core.api.TermixApi
import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.model.TerminalConnectionState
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.ConcurrentHashMap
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
        val effectiveParseDispatcher = resolveParseDispatcher()
        scope.launch(effectiveParseDispatcher) {
            for (frame in incomingFrames) {
                val session = frame.session
                if (!isSessionCurrentForDrain(session)) {
                    session.markFrameFinished(discardEndAction = true)
                    continue
                }
                try {
                    when (frame) {
                        is IncomingFrame.Text ->
                            handleIncomingMessage(session.config, frame.webSocket, frame.text)
                        is IncomingFrame.Binary -> {
                            val decoded = session.utf8Decoder.decode(frame.bytes)
                            if (decoded.isNotEmpty()) {
                                handleIncomingMessage(session.config, frame.webSocket, decoded)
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

    private fun resolveParseDispatcher(): CoroutineDispatcher {
        if (parseDispatcher != null) return parseDispatcher
        val scopeDispatcher = scope.coroutineContext[ContinuationInterceptor] as? CoroutineDispatcher
        return if (scopeDispatcher == null || scopeDispatcher === Dispatchers.IO) {
            Dispatchers.Default
        } else {
            scopeDispatcher
        }
    }

    private fun emitLifecycleEvent(event: TerminalEvent) {
        if (!_events.tryEmit(event)) {
            scope.launch { _events.emit(event) }
        }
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

        emitLifecycleEvent(
            TerminalEvent.StateChanged(
                tabId = tabId,
                state = TerminalConnectionState.Connecting,
            )
        )

        when (val result = openSocket(config, generation)) {
            is OpenResult.Opened -> Unit
            is OpenResult.Expired -> handleDataExpired(config, result.code, result.reason)
            is OpenResult.Failed -> emitError(tabId, result.message, result.cause)
        }
    }

    /** Also printed in the tab, because that is where the user looks. Retries stay quiet until the last one. */
    private fun emitError(tabId: String, message: String, cause: Throwable? = null) {
        if (!reconnectAttempts.containsKey(tabId)) {
            emitLifecycleEvent(TerminalEvent.Output(tabId = tabId, data = "\r\n[Helix] $message\r\n"))
        }
        emitLifecycleEvent(TerminalEvent.Error(tabId = tabId, message = message, cause = cause))
        emitLifecycleEvent(
            TerminalEvent.StateChanged(tabId = tabId, state = TerminalConnectionState.Error, message = message)
        )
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
        emitLifecycleEvent(
            TerminalEvent.StateChanged(
                tabId = tabId,
                state = TerminalConnectionState.Reconnecting,
                message = "Reconnecting (attempt $attempt/$MAX_RECONNECT_ATTEMPTS)",
            )
        )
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

    private fun handleDataExpired(config: TerminalSessionConfig, code: Int, reason: String) {
        val tabId = config.tabId
        val reauth = onDataExpiredReauth
        val now = clockMs()
        val last = lastReauthAtMs[tabId]
        if (reauth == null || (last != null && now - last < REAUTH_MIN_INTERVAL_MS)) {
            emitDataExpired(tabId, code, reason)
            return
        }
        lastReauthAtMs[tabId] = now
        cancelRetry(tabId)
        val expectedGeneration = currentTabGeneration(tabId)
        closeAndDiscardSession(tabId, "Re-authenticating")
        emitLifecycleEvent(
            TerminalEvent.StateChanged(
                tabId = tabId,
                state = TerminalConnectionState.Reconnecting,
                message = "Re-authenticating",
            )
        )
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
                emitDataExpired(tabId, code, reason)
                return@launch
            }
            val reconnectConfig = config.copy(size = lastSizes[tabId] ?: config.size)
            when (val result = openSocket(reconnectConfig, expectedGeneration)) {
                is OpenResult.Opened -> Unit
                is OpenResult.Expired -> emitDataExpired(tabId, result.code, result.reason)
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

    override suspend fun sendInput(tabId: String, data: String) {
        val session = sessions[tabId] ?: return
        val payload = buildJsonObject {
            put("type", "input")
            put("data", data)
        }
        session.webSocket.send(json.encodeToString(JsonObject.serializer(), payload))
    }

    override suspend fun resize(tabId: String, cols: Int, rows: Int) {
        val session = sessions[tabId] ?: return
        val safeCols = cols.coerceAtLeast(1)
        val safeRows = rows.coerceAtLeast(1)
        lastSizes[tabId] = TerminalSize(cols = safeCols, rows = safeRows)
        val payload = buildJsonObject {
            put("type", "resize")
            put("cols", safeCols)
            put("rows", safeRows)
            putJsonObject("data") {
                put("cols", safeCols)
                put("rows", safeRows)
            }
        }
        session.webSocket.send(json.encodeToString(JsonObject.serializer(), payload))
    }

    override suspend fun attachTmux(tabId: String, session: String) {
        val active = sessions[tabId] ?: return
        val payload = buildJsonObject {
            put("type", "tmux_attach")
            put("session", session)
            putJsonObject("data") {
                put("session", session)
            }
        }
        active.webSocket.send(json.encodeToString(JsonObject.serializer(), payload))
    }

    override suspend fun detachTmux(tabId: String) {
        val active = sessions[tabId] ?: return
        val payload = buildJsonObject {
            put("type", "tmux_detach")
            putJsonObject("data") {}
        }
        active.webSocket.send(json.encodeToString(JsonObject.serializer(), payload))
    }

    suspend fun attachSession(
        tabId: String,
        sessionId: String,
        size: TerminalSize = TerminalSize(),
    ) {
        val active = sessions[tabId] ?: return
        val payload = buildJsonObject {
            put("type", "attachSession")
            put("sessionId", sessionId)
            putJsonObject("data") {
                put("sessionId", sessionId)
                put("cols", size.cols)
                put("rows", size.rows)
            }
        }
        active.webSocket.send(json.encodeToString(JsonObject.serializer(), payload))
    }

    suspend fun sendPing(tabId: String) {
        val active = sessions[tabId] ?: return
        val payload = buildJsonObject {
            put("type", "ping")
        }
        active.webSocket.send(json.encodeToString(JsonObject.serializer(), payload))
    }

    override suspend fun disconnect(tabId: String) {
        cancelRetry(tabId)
        reconnectAttempts.remove(tabId)
        activeConfigs.remove(tabId)
        lastSizes.remove(tabId)
        nextTabGeneration(tabId)
        closeAndDiscardSession(tabId, "Client disconnected")
        emitLifecycleEvent(
            TerminalEvent.StateChanged(
                tabId = tabId,
                state = TerminalConnectionState.Disconnected,
            )
        )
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
            val baseConfig = sessions[tabId]?.config ?: activeConfigs[tabId] ?: continue
            val reconnectConfig = baseConfig.copy(size = lastSizes[tabId] ?: baseConfig.size)
            cancelRetry(tabId)
            reconnectAttempts.remove(tabId)
            val generation = nextTabGeneration(tabId)
            sessions.remove(tabId)?.let { old ->
                old.discard()
                old.webSocket.close(WS_CLOSE_NORMAL, "Network changed")
                old.webSocket.cancel()
            }
            emitLifecycleEvent(
                TerminalEvent.StateChanged(
                    tabId = tabId,
                    state = TerminalConnectionState.Reconnecting,
                    message = "Network changed; reconnecting",
                )
            )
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
    }

    fun resolveEndpointUrl(target: TerminalTarget): String {
        val path = when (target) {
            is TerminalTarget.SshHost -> SSH_WS_PATH
            is TerminalTarget.DockerConsole -> DOCKER_CONSOLE_WS_PATH
        }
        val rawBase = baseUrlProvider().trim().trimEnd('/')
        val wsBase = when {
            rawBase.startsWith("https://", ignoreCase = true) ->
                "wss://" + rawBase.substring("https://".length)
            rawBase.startsWith("http://", ignoreCase = true) ->
                "ws://" + rawBase.substring("http://".length)
            else -> rawBase
        }
        return "$wsBase$path"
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
        fun isCurrent(webSocket: WebSocket) = sessions[tabId]?.webSocket === webSocket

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
                    if (!isCurrent(webSocket)) return
                    reconnectAttempts.remove(tabId)
                    val initFrame = buildInitialHandshakeFrame(config)
                    webSocket.send(initFrame)
                    emitLifecycleEvent(
                        TerminalEvent.StateChanged(
                            tabId = tabId,
                            state = TerminalConnectionState.Connected,
                        )
                    )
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
                        runOrDeferEnd(session) { handleClose(config, code, reason) }
                    }
                }
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                synchronized(lock) {
                    claimEnd(webSocket)?.let { session ->
                        runOrDeferEnd(session) { handleClose(config, code, reason) }
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                synchronized(lock) {
                    val session = claimEnd(webSocket) ?: return
                    val bodyOrReason = t.message.orEmpty()
                    val responseCode = response?.code
                    runOrDeferEnd(session) {
                        handleFailureEnd(config, t, bodyOrReason, responseCode)
                    }
                }
            }
        }
    }

    private fun handleFailureEnd(
        config: TerminalSessionConfig,
        t: Throwable,
        bodyOrReason: String,
        responseCode: Int?,
    ) {
        val tabId = config.tabId
        if (responseCode == HTTP_UNAUTHORIZED || AuthError.isDataExpiredBody(bodyOrReason)) {
            handleDataExpired(
                config = config,
                code = WS_CLOSE_DATA_EXPIRED,
                reason = bodyOrReason.ifBlank { AuthError.CODE_DATA_EXPIRED },
            )
        } else {
            val message = failureMessage(tabId, t, responseCode)
            emitError(tabId, message, t)
            scheduleReconnect(config, message)
        }
    }

    private suspend fun handleIncomingMessage(config: TerminalSessionConfig, webSocket: WebSocket, text: String) {
        val tabId = config.tabId
        val trimmed = text.trim()
        if (!trimmed.startsWith("{")) {
            _events.emit(TerminalEvent.Output(tabId = tabId, data = text))
            return
        }

        try {
            val obj = json.parseToJsonElement(trimmed).jsonObject
            handleJsonMessage(config, webSocket, trimmed, obj)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Failed to handle terminal JSON frame for tab=$tabId; emitting raw text", e)
            _events.emit(TerminalEvent.Output(tabId = tabId, data = text))
        }
    }

    private suspend fun handleJsonMessage(
        config: TerminalSessionConfig,
        webSocket: WebSocket,
        trimmed: String,
        obj: JsonObject,
    ) {
        val tabId = config.tabId
        val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
        when (type) {
            "ping" -> {
                val pong = buildJsonObject { put("type", "pong") }
                webSocket.send(json.encodeToString(JsonObject.serializer(), pong))
            }
            "pong" -> Unit
            "output", "data", "stdout", "stderr", "terminalData" -> {
                _events.emit(TerminalEvent.Output(tabId = tabId, data = extractOutputData(obj)))
            }
            "connected", "ready", "sessionCreated", "attached" -> emitConnectedState(tabId, obj)
            "error" -> handleErrorFrame(config, trimmed, obj)
            "password_required", "passphrase_required", "totp_required", "totp_retry",
            "auth_method_not_available" -> handleInteractiveAuthPrompt(tabId, type, obj)
            "disconnected", "exit", "closed" -> {
                val msg = obj["message"]?.jsonPrimitive?.contentOrNull
                _events.emit(
                    TerminalEvent.StateChanged(
                        tabId = tabId,
                        state = TerminalConnectionState.Disconnected,
                        message = msg,
                    )
                )
            }
            else -> {
                val fallbackData = (obj["data"] as? JsonPrimitive)?.contentOrNull
                if (fallbackData != null) {
                    _events.emit(TerminalEvent.Output(tabId = tabId, data = fallbackData))
                }
            }
        }
    }

    private suspend fun emitConnectedState(tabId: String, obj: JsonObject) {
        val sessionId = obj["sessionId"]?.jsonPrimitive?.contentOrNull
            ?: (obj["data"] as? JsonObject)?.get("sessionId")?.jsonPrimitive?.contentOrNull
        _events.emit(
            TerminalEvent.StateChanged(
                tabId = tabId,
                state = TerminalConnectionState.Connected,
                sessionId = sessionId,
            )
        )
    }

    private suspend fun handleErrorFrame(config: TerminalSessionConfig, trimmed: String, obj: JsonObject) {
        val tabId = config.tabId
        val errorMsg = obj["message"]?.jsonPrimitive?.contentOrNull
            ?: obj["error"]?.jsonPrimitive?.contentOrNull
            ?: (obj["data"] as? JsonPrimitive)?.contentOrNull
            ?: (obj["data"] as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
            ?: trimmed
        val code = obj["code"]?.jsonPrimitive?.contentOrNull
            ?: (obj["data"] as? JsonObject)?.get("code")?.jsonPrimitive?.contentOrNull

        if (AuthError.isDataExpiredBody(errorMsg) || AuthError.isDataExpiredBody(code)) {
            handleDataExpired(config, WS_CLOSE_DATA_EXPIRED, errorMsg)
        } else {
            // Also print it in the tab: otherwise a failed SSH login (e.g. "All configured
            // authentication methods failed") leaves the tab at "Waiting for shell prompt".
            _events.emit(TerminalEvent.Output(tabId = tabId, data = "\r\n[Termix] $errorMsg\r\n"))
            _events.emit(TerminalEvent.Error(tabId = tabId, message = errorMsg))
        }
    }

    private suspend fun handleInteractiveAuthPrompt(tabId: String, type: String, obj: JsonObject) {
        val detail = obj["message"]?.jsonPrimitive?.contentOrNull
            ?: (obj["data"] as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
        val msg = "Host asks for $type" + (detail?.let { ": $it" } ?: "") +
            ". Helix cannot answer interactive SSH prompts; give this host key or stored-password auth in Termix."
        _events.emit(TerminalEvent.Output(tabId = tabId, data = "\r\n[Termix] $msg\r\n"))
        _events.emit(TerminalEvent.Error(tabId = tabId, message = msg))
    }

    private fun handleClose(config: TerminalSessionConfig, code: Int, reason: String) {
        val tabId = config.tabId
        Log.w(LOG_TAG, "Termix closed tab=$tabId with $code \"$reason\"")
        if (code == WS_CLOSE_DATA_EXPIRED || AuthError.isDataExpiredBody(reason)) {
            handleDataExpired(
                config = config,
                code = code,
                reason = reason.ifBlank { AuthError.CODE_DATA_EXPIRED },
            )
        } else {
            emitLifecycleEvent(
                TerminalEvent.StateChanged(
                    tabId = tabId,
                    state = TerminalConnectionState.Disconnected,
                    message = reason.takeIf { it.isNotBlank() },
                )
            )
            // Reconnect on any server-side close, including a clean 1000 (owner decision 2026-11-22).
            // A user disconnect() removes the session first, so claimEnd() skips this path and it stays final.
            scheduleReconnect(config, reason.ifBlank { "Termix closed the connection" })
        }
    }

    private fun emitDataExpired(tabId: String, closeCode: Int, reason: String) {
        emitLifecycleEvent(
            TerminalEvent.DataExpired(
                tabId = tabId,
                closeCode = closeCode,
                reason = reason,
            )
        )
        emitLifecycleEvent(
            TerminalEvent.StateChanged(
                tabId = tabId,
                state = TerminalConnectionState.DataExpired,
                message = reason,
            )
        )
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

    private var inFlightFrames: Int = 0
    private var deferredEndAction: (() -> Unit)? = null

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

private fun buildHandshakeJson(config: TerminalSessionConfig, json: Json): String {
    val cols = config.size.cols.coerceAtLeast(1)
    val rows = config.size.rows.coerceAtLeast(1)

    val root = when (val target = config.target) {
        is TerminalTarget.SshHost -> buildJsonObject {
            put("type", "connectToHost")
            putJsonObject("data") {
                putJsonObject("hostConfig") {
                    put("id", target.hostId)
                    if (target.hostName.isNotBlank()) put("name", target.hostName)
                    config.hostIp?.takeIf { it.isNotBlank() }?.let { put("ip", it) }
                    put("port", config.hostPort)
                    config.hostUsername?.takeIf { it.isNotBlank() }?.let { put("username", it) }
                }
                put("cols", cols)
                put("rows", rows)
                target.initialPath?.takeIf { it.isNotBlank() }?.let { put("initialPath", it) }
                target.executeCommand?.takeIf { it.isNotBlank() }?.let { put("executeCommand", it) }
                target.tmuxSession?.takeIf { it.isNotBlank() }?.let { put("tmuxAttachSession", it) }
            }
        }

        is TerminalTarget.DockerConsole -> buildJsonObject {
            put("type", "connect")
            putJsonObject("data") {
                putJsonObject("hostConfig") {
                    put("id", target.hostId)
                    if (target.hostName.isNotBlank()) put("name", target.hostName)
                }
                put("containerId", target.containerId)
                // Termix refuses a path here ("Invalid shell"): it knows bash, sh, ash and zsh by name.
                put("shell", target.shell.substringAfterLast('/').ifBlank { "sh" })
                put("cols", cols)
                put("rows", rows)
            }
        }
    }
    return json.encodeToString(JsonObject.serializer(), root)
}

private fun extractOutputData(obj: JsonObject): String {
    val dataField = obj["data"]
    return when (dataField) {
        is JsonPrimitive -> dataField.contentOrNull.orEmpty()
        is JsonObject -> dataField["data"]?.jsonPrimitive?.contentOrNull
            ?: dataField["output"]?.jsonPrimitive?.contentOrNull
            ?: dataField.toString()
        else -> obj["output"]?.jsonPrimitive?.contentOrNull.orEmpty()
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
