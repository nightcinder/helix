package com.onyxlens.helix.selkies

import com.onyxlens.helix.core.model.DesktopFailure
import java.util.concurrent.CopyOnWriteArrayList

internal class FakeSelkiesUpstream : SelkiesUpstream {
    var http: (String, String, Map<String, String>, ByteArray?) -> SelkiesUpstreamHttpResponse = { _, _, _, _ ->
        SelkiesUpstreamHttpResponse(200, "OK", mapOf("content-type" to "text/plain"), "ok".toByteArray())
    }
    var webSocket: ((String, Map<String, String>, SelkiesUpstreamSocketListener) -> SelkiesUpstreamSocket)? = null
    val requests = CopyOnWriteArrayList<Triple<String, String, Map<String, String>>>()
    @Volatile var closed = false
    @Volatile var lastBody: ByteArray? = null

    override fun execute(
        method: String,
        pathAndQuery: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): SelkiesUpstreamHttpResponse {
        requests += Triple(method, pathAndQuery, headers)
        lastBody = body
        return http(method, pathAndQuery, headers, body)
    }

    override fun openWebSocket(
        pathAndQuery: String,
        headers: Map<String, String>,
        listener: SelkiesUpstreamSocketListener,
    ): SelkiesUpstreamSocket {
        requests += Triple("WS", pathAndQuery, headers)
        val open = webSocket ?: error("no websocket handler")
        return open(pathAndQuery, headers, listener)
    }

    override fun close() {
        closed = true
    }
}

internal class FakeUpstreamSocket : SelkiesUpstreamSocket {
    val texts = CopyOnWriteArrayList<String>()
    val binaries = CopyOnWriteArrayList<ByteArray>()
    @Volatile var closedCode: Int? = null
    @Volatile var cancelled = false

    override fun sendText(text: String): Boolean {
        texts += text
        return true
    }

    override fun sendBinary(data: ByteArray): Boolean {
        binaries += data
        return true
    }

    override fun close(code: Int, reason: String) {
        closedCode = code
    }

    override fun cancel() {
        cancelled = true
    }
}
