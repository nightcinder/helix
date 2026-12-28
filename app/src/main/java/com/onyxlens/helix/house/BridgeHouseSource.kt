package com.onyxlens.helix.house

import com.onyxlens.helix.tailnet.HomeRouteUnavailableException
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
private const val WS_NORMAL_CLOSURE = 1000
private const val PAGE_VAR_BUFFER = 64
private const val MAX_LEVEL_PERCENT = 100

/**
 * Live [HouseSource] and [HousePageSource] backed by c4-bridge's `/house` endpoints.
 *
 * Enforces `https://` unless [allowCleartextForTests] is explicitly set for local loopback unit tests.
 * Never keeps stale values as [HouseState.Live]: any socket drop or `unreachable` message immediately
 * switches [state] to [HouseState.Unreachable] with the last known update timestamp.
 */
class BridgeHouseSource(
    baseUrl: String,
    private val client: OkHttpClient,
    signedIn: Flow<Boolean>,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val reconnectDelaysMs: List<Long> = DEFAULT_RECONNECT_DELAYS_MS,
    allowCleartextForTests: Boolean = false,
    private val onManualReconnect: () -> Unit = {},
) : HouseSource, HousePageSource {

    private val json = Json { ignoreUnknownKeys = true }
    private val baseHttpUrl: HttpUrl? = parseAllowedBaseUrl(baseUrl, allowCleartextForTests)

    private val _state = MutableStateFlow<HouseState>(
        if (baseHttpUrl == null) HouseState.Unreachable() else HouseState.Connecting,
    )
    override val state: StateFlow<HouseState> = _state.asStateFlow()

    private val _pageVariables = MutableSharedFlow<HousePageVariable>(
        extraBufferCapacity = PAGE_VAR_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val pageVariables: Flow<HousePageVariable> = _pageVariables.asSharedFlow()

    private val lock = Any()
    private var isSignedIn = false
    private var connGen = 0L
    private var activeWs: WebSocket? = null
    private var loopJob: Job? = null
    private var lastUpdateMs: Long? = null

    init {
        if (baseHttpUrl != null) {
            scope.launch {
                signedIn.distinctUntilChanged().collect(::onSignedInChanged)
            }
        }
    }

    private fun onSignedInChanged(signedIn: Boolean) {
        synchronized(lock) {
            isSignedIn = signedIn
            if (!signedIn) {
                stopLocked(clearLastUpdate = true)
                _state.value = HouseState.Connecting
            } else if (loopJob == null || loopJob?.isActive != true) {
                startLoopLocked()
            }
        }
    }

    override fun reconnect() {
        if (baseHttpUrl == null) return
        synchronized(lock) {
            if (!isSignedIn) return
            onManualReconnect()
            stopLocked(clearLastUpdate = false)
            _state.value = HouseState.Connecting
            startLoopLocked()
        }
    }

    /** Called when the active network or tailnet route changes so the socket reconnects immediately. */
    fun onNetworkChanged() = reconnect()

    private fun stopLocked(clearLastUpdate: Boolean) {
        connGen++
        loopJob?.cancel()
        loopJob = null
        activeWs?.cancel()
        activeWs = null
        if (clearLastUpdate) lastUpdateMs = null
    }

    private fun startLoopLocked() {
        val base = baseHttpUrl ?: return
        val loopGen = ++connGen
        val wsUrl = base.newBuilder()
            .addPathSegments("house/ws")
            .build()
        loopJob = scope.launch {
            var attempt = 0
            while (isActive) {
                val gotLive = CompletableDeferred<Unit>()
                val done = CompletableDeferred<Unit>()
                val ws = openWebSocket(
                    client = client,
                    wsUrl = wsUrl,
                    onMessage = { text ->
                        if (synchronized(lock) { connGen == loopGen && isSignedIn }) {
                            handleMessage(text, loopGen, gotLive)
                        }
                    },
                    onDrop = { error ->
                        val reason = (error as? HomeRouteUnavailableException)?.message?.takeIf { it.isNotBlank() }
                        markUnreachable(loopGen, reason)
                        done.complete(Unit)
                    },
                )
                synchronized(lock) {
                    if (connGen != loopGen) {
                        ws.cancel()
                        return@launch
                    }
                    activeWs = ws
                }
                try {
                    done.await()
                } finally {
                    ws.cancel()
                }
                if (!isActive || synchronized(lock) { connGen != loopGen }) return@launch
                if (gotLive.isCompleted) attempt = 0
                val delayMs = reconnectDelaysMs.getOrElse(attempt) {
                    reconnectDelaysMs.lastOrNull() ?: DEFAULT_RECONNECT_DELAYS_MS.first()
                }
                attempt++
                delay(delayMs)
            }
        }
    }

    private fun markUnreachable(gen: Long, reason: String? = null) {
        synchronized(lock) {
            if (connGen != gen || !isSignedIn) return
            _state.value = HouseState.Unreachable(lastUpdateMs, reason)
        }
    }

    private fun handleMessage(text: String, gen: Long, gotLive: CompletableDeferred<Unit>) {
        val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
        when ((obj["type"] as? JsonPrimitive)?.contentOrNull) {
            "snapshot" -> {
                val roomsArr = obj["rooms"] as? JsonArray
                if (roomsArr != null) {
                    val rooms = parseRooms(roomsArr)
                    val ts = (obj["updatedAtMs"] as? JsonPrimitive)?.longOrNull ?: clock()
                    val applied = synchronized(lock) {
                        if (connGen == gen && isSignedIn) {
                            lastUpdateMs = ts
                            _state.value = HouseState.Live(rooms)
                            true
                        } else {
                            false
                        }
                    }
                    if (applied) {
                        gotLive.complete(Unit)
                    }
                }
            }
            "unreachable" -> markUnreachable(gen)
            "page_var" -> {
                val pageId = (obj["pageId"] as? JsonPrimitive)?.contentOrNull
                val varName = (obj["var"] as? JsonPrimitive)?.contentOrNull
                if (pageId != null && varName != null) {
                    val value = (obj["value"] as? JsonPrimitive)?.contentOrNull ?: ""
                    _pageVariables.tryEmit(HousePageVariable(pageId, varName, value))
                }
            }
        }
    }

    override suspend fun set(id: String, value: HouseValue) {
        val base = requireBaseUrl()
        val safeId = requireSafeSegment(id)
        val url = base.newBuilder()
            .addPathSegments("house/tiles")
            .addPathSegment(safeId)
            .build()
        val body = encodeHouseValue(value).toString().toRequestBody(JSON_MEDIA_TYPE)
        executeExpectOk(client, Request.Builder().url(url).post(body).build(), json, requireOk = true)
    }

    override suspend fun loadPage(id: String): HousePageDocument {
        val base = requireBaseUrl()
        val safeId = requireSafeSegment(id)
        val url = base.newBuilder()
            .addPathSegments("house/pages")
            .addPathSegment(safeId)
            .build()
        val text = executeExpectOk(client, Request.Builder().url(url).get().build(), json, requireOk = false)
        return parsePageDocument(safeId, text, json)
    }

    override suspend fun sendPageCommand(id: String, command: String) {
        val base = requireBaseUrl()
        val safeId = requireSafeSegment(id)
        val url = base.newBuilder()
            .addPathSegments("house/pages")
            .addPathSegment(safeId)
            .addPathSegment("command")
            .build()
        val payload = buildJsonObject { put("command", command) }.toString().toRequestBody(JSON_MEDIA_TYPE)
        executeExpectOk(client, Request.Builder().url(url).post(payload).build(), json, requireOk = true)
    }

    private fun requireBaseUrl(): HttpUrl =
        baseHttpUrl ?: throw IOException("House URL is not configured or not HTTPS.")

    companion object {
        val DEFAULT_RECONNECT_DELAYS_MS = listOf(1_000L, 2_000L, 5_000L, 10_000L, 30_000L)

        internal fun parseAllowedBaseUrl(raw: String, allowCleartextForTests: Boolean): HttpUrl? {
            val url = raw.trim().trimEnd('/').takeIf { it.isNotEmpty() }?.toHttpUrlOrNull()
            return url?.takeIf {
                it.scheme == "https" || (allowCleartextForTests && it.scheme == "http" && it.host in LOOPBACK_HOSTS)
            }
        }

        private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost")
        private val DOT_SEGMENTS = setOf(".", "..")

        private fun requireSafeSegment(id: String): String {
            val bad = id.isBlank() || id in DOT_SEGMENTS || id.any { it == '/' || it == '\\' }
            if (bad) throw IOException("Invalid house identifier.")
            return id
        }
    }
}

private fun openWebSocket(
    client: OkHttpClient,
    wsUrl: HttpUrl,
    onMessage: (String) -> Unit,
    onDrop: (Throwable?) -> Unit,
): WebSocket = client.newWebSocket(
    Request.Builder().url(wsUrl).build(),
    object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            onMessage(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(WS_NORMAL_CLOSURE, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            onDrop(null)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            onDrop(t)
        }
    },
)

private fun parsePageDocument(fallbackId: String, text: String, json: Json): HousePageDocument {
    val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        ?: throw IOException("Invalid house page response.")
    val html = (obj["html"] as? JsonPrimitive)?.contentOrNull
        ?: throw IOException("House page response missing html.")
    val varsObj = obj["variables"] as? JsonObject
    val vars = buildMap {
        varsObj?.forEach { (k, v) ->
            (v as? JsonPrimitive)?.contentOrNull?.let { put(k, it) }
        }
    }
    return HousePageDocument(
        id = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: fallbackId,
        html = html,
        variables = vars,
    )
}

private suspend fun executeExpectOk(
    client: OkHttpClient,
    request: Request,
    json: Json,
    requireOk: Boolean,
): String = suspendCancellableCoroutine { cont ->
    val call = client.newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            @Suppress("TooGenericExceptionCaught") // Ensure suspendCancellableCoroutine never hangs on callback errors.
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { resp ->
                        val contentType = resp.header("Content-Type")?.lowercase(Locale.US).orEmpty()
                        val text = resp.body.string()
                        val sameOrigin = resp.request.url.scheme == request.url.scheme &&
                            resp.request.url.host.equals(request.url.host, ignoreCase = true) &&
                            resp.request.url.port == request.url.port
                        val err = when {
                            !sameOrigin ->
                                "House bridge redirected unexpectedly to ${resp.request.url.host}"
                            !resp.isSuccessful -> "House bridge returned HTTP ${resp.code}"
                            !contentType.startsWith("application/json") -> "House bridge returned non-JSON response"
                            requireOk && (
                                (runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull())
                                    ?.get("ok") as? JsonPrimitive
                                )?.booleanOrNull != true -> "House bridge did not acknowledge command."
                            else -> null
                        }
                        if (err != null) throw IOException(err)
                        if (cont.isActive) cont.resume(text)
                    }
                } catch (e: Exception) {
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        },
    )
}

private fun encodeHouseValue(value: HouseValue): JsonObject = when (value) {
    is HouseValue.Level -> buildJsonObject {
        put("type", "level")
        put("percent", value.percent)
    }
    is HouseValue.Number -> buildJsonObject {
        put("type", "number")
        put("number", value.number)
    }
    is HouseValue.Shut -> buildJsonObject {
        put("type", "shut")
        put("shut", value.shut)
    }
    is HouseValue.Choice -> buildJsonObject {
        put("type", "choice")
        put("optionId", value.optionId)
    }
    HouseValue.Automatic -> buildJsonObject { put("type", "automatic") }
    HouseValue.Held -> error("Cannot set a room to Held.")
}

private fun parseRooms(array: JsonArray): List<HouseRoom> = array.mapNotNull { elem ->
    val obj = elem as? JsonObject ?: return@mapNotNull null
    val id = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
    val name = (obj["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
    val tiles = (obj["tiles"] as? JsonArray)?.mapNotNull(::parseTile).orEmpty()
    val ctrlObj = obj["control"] as? JsonObject
    val control = when ((ctrlObj?.get("type") as? JsonPrimitive)?.contentOrNull) {
        "automatic" -> RoomControl.Automatic
        "held" -> (ctrlObj["by"] as? JsonPrimitive)?.contentOrNull?.let { by ->
            RoomControl.Held(by = by, until = (ctrlObj["until"] as? JsonPrimitive)?.contentOrNull)
        }
        else -> null
    }
    HouseRoom(
        id = id,
        name = name,
        tiles = tiles,
        note = (obj["note"] as? JsonPrimitive)?.contentOrNull,
        control = control,
        wholeHouse = (obj["wholeHouse"] as? JsonPrimitive)?.booleanOrNull ?: false,
    )
}

private fun parseTile(elem: Any): HouseTile? {
    val obj = elem as? JsonObject
    val id = (obj?.get("id") as? JsonPrimitive)?.contentOrNull
    val name = (obj?.get("name") as? JsonPrimitive)?.contentOrNull
    return if (obj == null || id == null || name == null) {
        null
    } else {
        when ((obj["type"] as? JsonPrimitive)?.contentOrNull) {
            "level" -> parseLevelTile(obj, id, name)
            "stepper" -> parseStepperTile(obj, id, name)
            "door" -> parseDoorTile(obj, id, name)
            "scene" -> parseSceneTile(obj, id, name)
            "page" -> parsePageTile(obj, id, name)
            "status" -> HouseTile.Status(
                id = id,
                name = name,
                warning = (obj["warning"] as? JsonPrimitive)?.booleanOrNull ?: false,
            )
            else -> null
        }
    }
}

private fun parseLevelTile(obj: JsonObject, id: String, name: String): HouseTile.Level {
    val kind = when ((obj["kind"] as? JsonPrimitive)?.contentOrNull) {
        "neutral_lamp" -> LevelKind.NEUTRAL_LAMP
        "curtain" -> LevelKind.CURTAIN
        else -> LevelKind.WARM_LAMP
    }
    val rawPercent = (obj["percent"] as? JsonPrimitive)?.intOrNull
    val reportedAnswers = (obj["answers"] as? JsonPrimitive)?.booleanOrNull ?: true
    return HouseTile.Level(
        id = id,
        name = name,
        percent = (rawPercent ?: 0).coerceIn(0, MAX_LEVEL_PERCENT),
        kind = kind,
        dimmable = (obj["dimmable"] as? JsonPrimitive)?.booleanOrNull ?: true,
        answers = rawPercent != null && reportedAnswers,
        note = (obj["note"] as? JsonPrimitive)?.contentOrNull,
    )
}

private fun parseStepperTile(obj: JsonObject, id: String, name: String): HouseTile.Stepper? {
    val min = (obj["min"] as? JsonPrimitive)?.intOrNull
    val max = (obj["max"] as? JsonPrimitive)?.intOrNull
    val number = (obj["number"] as? JsonPrimitive)?.intOrNull
    val range = if (min != null && max != null && min <= max) min..max else null
    return if (range == null || number == null) {
        null
    } else {
        HouseTile.Stepper(
            id = id,
            name = name,
            number = number.coerceIn(range.first, range.last),
            range = range,
            step = ((obj["step"] as? JsonPrimitive)?.intOrNull ?: 1).coerceAtLeast(1),
            unit = (obj["unit"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            note = (obj["note"] as? JsonPrimitive)?.contentOrNull,
        )
    }
}

private fun parseDoorTile(obj: JsonObject, id: String, name: String): HouseTile.Door? {
    val shut = (obj["shut"] as? JsonPrimitive)?.booleanOrNull ?: return null
    val kind = if ((obj["kind"] as? JsonPrimitive)?.contentOrNull == "lock") DoorKind.LOCK else DoorKind.DOOR
    return HouseTile.Door(
        id = id,
        name = name,
        kind = kind,
        shut = shut,
        note = (obj["note"] as? JsonPrimitive)?.contentOrNull,
        warning = (obj["warning"] as? JsonPrimitive)?.booleanOrNull ?: false,
    )
}

private fun parseSceneTile(obj: JsonObject, id: String, name: String): HouseTile.Scene {
    val options = (obj["options"] as? JsonArray)?.mapNotNull { opt ->
        val o = opt as? JsonObject ?: return@mapNotNull null
        val oid = (o["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        val oname = (o["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        SceneOption(oid, oname)
    }.orEmpty()
    return HouseTile.Scene(
        id = id,
        name = name,
        options = options,
        activeId = (obj["activeId"] as? JsonPrimitive)?.contentOrNull,
    )
}

private fun parsePageTile(obj: JsonObject, id: String, name: String): HouseTile.Page {
    val cameras = (obj["cameras"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        .orEmpty()
    return HouseTile.Page(
        id = id,
        name = name,
        note = (obj["note"] as? JsonPrimitive)?.contentOrNull,
        cameras = cameras,
        hasWebPage = (obj["hasWebPage"] as? JsonPrimitive)?.booleanOrNull ?: false,
    )
}
