package com.onyxlens.helix.testmode

import com.onyxlens.helix.api.DefaultTermixJson
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixHost
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

/** One HTTP answer. [delayMs] is how long Termix works on it before it sends the first byte. */
internal class Reply(val status: Int, val body: JsonElement, val delayMs: Long = 0)

/**
 * Answers the Docker, file manager and live metrics calls the way Termix does, without a network. The real API clients
 * run on top, so their parsing and their timeouts are part of what test mode shows.
 *
 * The replies were taken from the source of Plugin-Docker 1.5.0, Plugin-File-Manager 1.5.0, Plugin-Host-Metrics 1.6.1
 * and plugin-sdk 2.13.1. See `docs/testing.md` for which host shows what.
 */
internal class FakeTermixServer(private val pause: (Long) -> Unit = Thread::sleep) : Interceptor {
    /** The client picks the session id, as with Termix. */
    private val hostBySession = ConcurrentHashMap<String, Long>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val reply = answer(request)
        // A socket gives up after the read timeout. No socket is used here, so that is done by hand.
        val patience = chain.readTimeoutMillis().toLong()
        if (patience in 1 until reply.delayMs) {
            pause(patience)
            throw SocketTimeoutException("timeout")
        }
        if (reply.delayMs > 0) pause(reply.delayMs)
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(reply.status)
            .message("test mode")
            .body(reply.body.toString().toResponseBody(JSON_TYPE))
            .build()
    }

    private fun answer(request: Request): Reply {
        val path = request.url.encodedPathSegments
        val plugin = path.getOrNull(1)
        return when {
            path.take(HOST_PATH.size) == HOST_PATH -> host(path.last())
            path.firstOrNull() != "plugin-api" -> notFound()
            plugin == "docker" -> docker(request, path.drop(2))
            plugin == "file-manager" -> files(request, path.last())
            plugin == "host-metrics" && "live" in path -> TermixMetricsReplies.live(path.last().toLongOrNull())
            else -> notFound()
        }
    }

    private fun host(id: String): Reply {
        val host = TestFixtures.hosts.firstOrNull { it.id == id.toLongOrNull() } ?: return notFound()
        return Reply(OK, DefaultTermixJson.encodeToJsonElement(TermixHost.serializer(), host))
    }

    private fun docker(request: Request, path: List<String>): Reply {
        val body = request.json()
        if (path == listOf("ssh", "connect")) return connect(body, TermixDockerReplies::connect)
        val session = if (path.first() == "ssh") body.text("sessionId") else path.getOrNull(1)
        val hostId = hostBySession[session] ?: return failed(BAD_REQUEST, "SSH session not found or not connected")
        return if (path.first() == "ssh") {
            TermixDockerReplies.keepalive()
        } else {
            val running = request.url.queryParameter("all") == "false"
            TermixDockerReplies.answer(hostId, request.method, listOf(path.first()) + path.drop(2), body, running)
        }
    }

    private fun files(request: Request, call: String): Reply {
        val body = request.json()
        if (call == "connect") return connect(body, TermixFileReplies::connect)
        val session = request.url.queryParameter("sessionId") ?: body.text("sessionId") ?: body.text("sourceSessionId")
        // The file manager has its own words for a session it does not know.
        val hostId = hostBySession[session] ?: return failed(BAD_REQUEST, "SSH connection not established")
        val path = request.url.queryParameter("path") ?: body.text("path").orEmpty()
        return TermixFileReplies.answer(hostId, call, path)
    }

    private fun connect(body: JsonObject, answer: (TermixHost) -> Reply): Reply {
        val session = body.text("sessionId")
        val hostId = body["hostId"]?.jsonPrimitive?.longOrNull
        if (session == null || hostId == null) return failed(BAD_REQUEST, "Missing sessionId or hostId")
        val host = TestFixtures.hosts.firstOrNull { it.id == hostId } ?: return failed(NOT_FOUND, "Host not found")
        return answer(host).also { if (it.status == OK) hostBySession[session] = hostId }
    }

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val HOST_PATH = listOf("host", "db", "host")

        /** Never leaves the device: every request is answered before a connection is made. */
        const val BASE_URL = "https://termix.example.com"

        fun client(server: FakeTermixServer): OkHttpClient = OkHttpClient.Builder().addInterceptor(server).build()
    }
}

internal const val OK = 200
internal const val BAD_REQUEST = 400
internal const val FORBIDDEN = 403
internal const val NOT_FOUND = 404
internal const val SERVER_ERROR = 500

internal fun notFound(): Reply = failed(NOT_FOUND, "Not found")

internal fun TermixHost.isUp(): Boolean = status == HostStatus.ONLINE

internal fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

private fun Request.json(): JsonObject {
    val text = body?.let { Buffer().also(it::writeTo).readUtf8() }.orEmpty()
    return if (text.isBlank()) JsonObject(emptyMap()) else DefaultTermixJson.parseToJsonElement(text).jsonObject
}
