package com.onyxlens.helix.selkies

import com.onyxlens.helix.api.requireTermixBaseUrl
import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.DesktopFailure
import com.onyxlens.helix.core.model.TermixApiException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Plugin-Selkies upstream over the app's shared OkHttp client. The client supplies the existing cookie jar,
 * outpost re-auth, Bearer JWT, TLS verification and tsnet routing off-LAN; no cookies or tokens cross into
 * the WebView. Redirects are not followed (the proxy client has `followRedirects(false)`), so a forward-auth
 * bounce is visible and becomes [DesktopFailure.Kind.SIGNED_OUT].
 */
internal class OkHttpSelkiesUpstream(
    private val client: OkHttpClient,
    private val baseUrlProvider: () -> String,
    private val isAuthHost: (String) -> Boolean = { false },
) : SelkiesUpstream {
    private val sockets = ConcurrentHashMap.newKeySet<WebSocket>()

    @Suppress("ThrowsCount") // Upstream, auth and route failures each carry their own safe reason.
    override fun execute(
        method: String,
        pathAndQuery: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): SelkiesUpstreamHttpResponse {
        val url = targetUrl(pathAndQuery)
        val contentType = headers["content-type"]?.toMediaTypeOrNull()
        val builder = Request.Builder()
            .url(url)
            .header("Accept", headers["accept"] ?: "application/json, text/plain, */*")
        copyHeaders(builder, headers)
        val requestBody = when {
            body != null -> body.toRequestBody(contentType)
            method in BODY_METHODS -> ByteArray(0).toRequestBody(contentType)
            else -> null
        }
        builder.method(method, requestBody)
        val response = try {
            client.newCall(builder.build()).execute()
        } catch (e: IOException) {
            throw SelkiesUpstreamFailure(UpstreamFailures.networkFailure(e), e)
        }
        response.use { resp ->
            val code = resp.code
            val responseBody = resp.body.bytes()
            if (code == HTTP_UNAUTHORIZED || AuthError.isDataExpiredBody(String(responseBody, Charsets.UTF_8))) {
                throw SelkiesUpstreamFailure(DesktopFailure(DesktopFailure.Kind.SIGNED_OUT))
            }
            val location = resp.header("Location")
            if (code in HTTP_REDIRECT_MIN..HTTP_REDIRECT_MAX &&
                UpstreamFailures.isAuthRedirect(isAuthHost, resp.request.url, location)
            ) {
                throw SelkiesUpstreamFailure(DesktopFailure(DesktopFailure.Kind.SIGNED_OUT))
            }
            val responseHeaders = buildMap {
                resp.headers.names().forEach { name ->
                    if (!name.equals("set-cookie", ignoreCase = true)) {
                        put(name.lowercase(), resp.headers(name).orEmpty().joinToString(", "))
                    }
                }
            }
            return SelkiesUpstreamHttpResponse(
                code = code,
                message = resp.message.ifBlank { "OK" },
                headers = responseHeaders,
                body = responseBody,
            )
        }
    }

    override fun openWebSocket(
        pathAndQuery: String,
        headers: Map<String, String>,
        listener: SelkiesUpstreamSocketListener,
    ): SelkiesUpstreamSocket {
        val url = targetUrl(pathAndQuery)
        val builder = Request.Builder().url(url).get()
        copyHeaders(builder, headers)
        val request = builder.build()
        val ws = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    listener.onOpen(response.header("Sec-WebSocket-Protocol"))
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    listener.onText(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    listener.onBinary(bytes.toByteArray())
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    listener.onClosing(code, reason)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    sockets.remove(webSocket)
                    listener.onClosed(code, reason)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    sockets.remove(webSocket)
                    listener.onFailure(UpstreamFailures.webSocketFailure(isAuthHost, request.url, t, response))
                }
            },
        )
        sockets.add(ws)
        // The caller stores the returned wrapper before frames arrive; onOpen only needs the WebSocket.
        return OkHttpSelkiesUpstreamSocket(ws)
    }

    override fun close() {
        val iterator = sockets.iterator()
        while (iterator.hasNext()) {
            val socket = iterator.next()
            iterator.remove()
            runCatching { socket.cancel() }
        }
    }

    private fun targetUrl(pathAndQuery: String): HttpUrl {
        val base = try {
            requireTermixBaseUrl(baseUrlProvider())
        } catch (e: TermixApiException.NotConfigured) {
            throw SelkiesUpstreamFailure(
                DesktopFailure(
                    DesktopFailure.Kind.UNREACHABLE,
                    "Connect to Termix in Settings to open a desktop",
                ),
                e,
            )
        }
        val raw = base.trimEnd('/') + pathAndQuery
        return raw.toHttpUrlOrNull()
            ?: throw SelkiesUpstreamFailure(
                DesktopFailure(DesktopFailure.Kind.UNREACHABLE, "The Termix address is not a valid URL"),
            )
    }

    private fun copyHeaders(builder: Request.Builder, headers: Map<String, String>) {
        for ((name, value) in headers) {
            val lower = name.lowercase()
            if (lower in SKIP_REQUEST_HEADERS) continue
            builder.header(name, value)
        }
    }

    private class OkHttpSelkiesUpstreamSocket(
        private val webSocket: WebSocket,
    ) : SelkiesUpstreamSocket {
        override fun sendText(text: String): Boolean = webSocket.send(text)

        override fun sendBinary(data: ByteArray): Boolean = webSocket.send(data.toByteString())

        override fun close(code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun cancel() {
            webSocket.cancel()
        }
    }


    private companion object {
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_REDIRECT_MIN = 300
        const val HTTP_REDIRECT_MAX = 399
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
            "content-type",
            "accept-encoding",
            "sec-websocket-key",
            "sec-websocket-version",
            "sec-websocket-extensions",
        )
    }
}
