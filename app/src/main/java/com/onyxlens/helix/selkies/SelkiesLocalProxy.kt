package com.onyxlens.helix.selkies

import com.onyxlens.helix.core.api.DesktopProxy
import com.onyxlens.helix.core.model.DesktopFailure
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Loopback-only proxy for one Selkies session. A WebView can only load the session page from
 * `http://127.0.0.1:<port>/plugin-api/selkies/s/<token>/`; HTTP calls below that path and WebSocket upgrades on
 * `/plugin-ws/selkies/stream?t=<token>&p=...` go through [upstream], so the existing Termix sign-in, outpost
 * re-auth, TLS checks and tsnet route apply. Requests outside this session's paths are refused and never reach Termix.
 */
internal class SelkiesLocalProxy(
    override val token: String,
    private val upstream: SelkiesUpstream,
    private val onFailure: (DesktopFailure) -> Unit,
) : DesktopProxy {
    private val server = ServerSocket(0, 50, InetAddress.getByName(LOOPBACK))
    override val port: Int = server.localPort
    override val pageUrl: String = "http://127.0.0.1:$port${SelkiesProxyRoutes.pageRoot(token)}"
    private val running = AtomicBoolean(true)
    private val reported = AtomicBoolean(false)
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val pool = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "selkies-desktop-proxy").apply { isDaemon = true }
    }

    init {
        pool.execute(::acceptLoop)
    }

    @Suppress("SwallowedException") // A closed listener socket is the normal shutdown path.
    private fun acceptLoop() {
        while (running.get()) {
            val client = try {
                server.accept()
            } catch (e: IOException) {
                if (!running.get()) return
                continue
            }
            clients.add(client)
            if (!running.get()) {
                if (clients.remove(client)) runCatching { client.close() }
                return
            }
            runCatching { pool.execute { serve(client) } }.onFailure {
                if (clients.remove(client)) runCatching { client.close() }
            }
        }
    }

    @Suppress("SwallowedException") // A closed WebView or proxy socket is not a protocol error.
    private fun serve(socket: Socket) {
        try {
            socket.use { client ->
                val input = BufferedInputStream(client.getInputStream())
                val output = BufferedOutputStream(client.getOutputStream())
                val request = HttpWire.readRequest(input) ?: return@use
                if (HttpWire.isWebSocketUpgrade(request)) {
                    serveWebSocket(client, input, output, request)
                } else {
                    serveHttp(output, request)
                }
            }
        } catch (e: IOException) {
            // A closed WebView or proxy socket is not a protocol error.
        } finally {
            clients.remove(socket)
        }
    }

    @Suppress("ReturnCount", "SwallowedException") // Each path writes one complete response and returns.
    private fun serveHttp(output: BufferedOutputStream, request: LocalHttpRequest) {
        if (request.method == "CONNECT" || !SelkiesProxyRoutes.isAllowedHttpPath(token, request.path)) {
            HttpWire.writeText(output, HTTP_FORBIDDEN, "Forbidden", "This desktop session does not serve that path.")
            return
        }
        val headers = forwardedHeaders(request.headers)
        val body = if (request.method in BODY_METHODS) request.body else null
        val response = try {
            upstream.execute(request.method, request.target, headers, body)
        } catch (e: SelkiesUpstreamFailure) {
            writeFailure(output, e.failure)
            reportFailure(e.failure)
            return
        } catch (e: IOException) {
            val failure = DesktopFailure(DesktopFailure.Kind.UNREACHABLE, "The desktop page could not be loaded.")
            writeFailure(output, failure)
            reportFailure(failure)
            return
        }
        if (isMainPage(request.path) && response.code >= HTTP_BAD_REQUEST) {
            HttpWire.writeResponse(output, response.code, response.message, response.headers, response.body)
            reportFailure(mainPageFailure(response.code))
            return
        }
        HttpWire.writeResponse(output, response.code, response.message, response.headers, response.body)
    }

    private fun serveWebSocket(
        socket: Socket,
        input: BufferedInputStream,
        output: BufferedOutputStream,
        request: LocalHttpRequest,
    ) {
        val key = request.header("sec-websocket-key")
        val valid = request.method == "GET" &&
            SelkiesProxyRoutes.isSafeTarget(request.target) &&
            SelkiesProxyRoutes.isAllowedWebSocketTarget(token, request.target) &&
            !key.isNullOrBlank()
        if (!valid) {
            HttpWire.writeText(
                output,
                HTTP_FORBIDDEN,
                "Forbidden",
                "This desktop session does not serve that socket.",
            )
            return
        }
        val headers = buildMap {
            request.header("sec-websocket-protocol")?.let { put("Sec-WebSocket-Protocol", it) }
            request.header("user-agent")?.let { put("User-Agent", it) }
        }
        WebSocketBridge(upstream, ::reportFailure, input, output, socket)
            .run(request.target, headers, key.orEmpty())
    }

    private fun mainPageFailure(code: Int): DesktopFailure = when (code) {
        HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> DesktopFailure(DesktopFailure.Kind.SIGNED_OUT)
        HTTP_NOT_FOUND -> DesktopFailure(DesktopFailure.Kind.SESSION_ENDED, "This desktop session has ended.")
        else -> DesktopFailure(
            DesktopFailure.Kind.PAGE_FAILED,
            "The desktop page did not load (HTTP $code).",
        )
    }

    private fun writeFailure(output: BufferedOutputStream, failure: DesktopFailure) {
        val code = if (failure.kind == DesktopFailure.Kind.SIGNED_OUT) HTTP_UNAUTHORIZED else HTTP_BAD_GATEWAY
        val message = if (code == HTTP_UNAUTHORIZED) "Unauthorized" else "Bad Gateway"
        runCatching {
            HttpWire.writeText(output, code, message, failure.detail ?: "The desktop page could not be loaded.")
        }
    }

    private fun forwardedHeaders(headers: Map<String, String>): Map<String, String> =
        headers.filterKeys { it !in SKIP_REQUEST_HEADERS }

    private fun reportFailure(failure: DesktopFailure) {
        if (running.get() && reported.compareAndSet(false, true)) onFailure(failure)
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        reported.set(true)
        runCatching { server.close() }
        val iterator = clients.iterator()
        while (iterator.hasNext()) {
            val client = iterator.next()
            iterator.remove()
            runCatching { client.close() }
        }
        runCatching { upstream.close() }
        pool.shutdownNow()
    }

    private fun isMainPage(path: String): Boolean {
        val root = SelkiesProxyRoutes.pageRoot(token)
        return path == root || path == root.trimEnd('/')
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val HTTP_BAD_REQUEST = 400
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_BAD_GATEWAY = 502
        val BODY_METHODS = setOf("POST", "PUT", "PATCH")
        val SKIP_REQUEST_HEADERS = setOf(
            "host",
            "connection",
            "keep-alive",
            "proxy-connection",
            "transfer-encoding",
            "te",
            "trailer",
            "upgrade",
            "content-length",
            "accept-encoding",
            "cookie",
            "authorization",
            "referer",
            "sec-websocket-key",
            "sec-websocket-version",
            "sec-websocket-extensions",
            "sec-websocket-protocol",
        )
    }
}
