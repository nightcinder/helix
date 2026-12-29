package com.onyxlens.helix.selkies

import com.onyxlens.helix.core.model.DesktopFailure
import java.net.Socket
import java.net.SocketException
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("StringShouldBeRawString", "MaxLineLength") // HTTP wire requests need explicit CRLF escapes.
class SelkiesLocalProxyTest {
    private val token = "a".repeat(43)

    @Test
    fun httpRequest_isForwardedWithSafeHeadersAndResponseHeaders() {
        val upstream = FakeSelkiesUpstream()
        val capturedHeaders = AtomicReference<Map<String, String>>()
        upstream.http = { _, _, headers, _ ->
            capturedHeaders.set(headers)
            SelkiesUpstreamHttpResponse(
                code = 200,
                message = "OK",
                headers = mapOf(
                    "content-type" to "text/html",
                    "content-security-policy" to "sandbox allow-scripts",
                    "access-control-allow-origin" to "null",
                ),
                body = "<html>ok</html>".toByteArray(),
            )
        }
        val failures = CopyOnWriteArrayList<DesktopFailure>()
        val proxy = SelkiesLocalProxy(token, upstream, { failures += it })
        try {
            Socket("127.0.0.1", proxy.port).use { socket ->
                socket.soTimeout = 3000
                val response = httpRequest(
                    socket,
                    "GET /plugin-api/selkies/s/$token/index?x=1 HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:${proxy.port}\r\nOrigin: null\r\nCookie: a=b\r\n" +
                        "Referer: http://127.0.0.1:${proxy.port}/plugin-api/selkies/s/$token/\r\n" +
                        "Authorization: Bearer secret\r\n\r\n",
                )
                assertTrue(response.startsWith("HTTP/1.1 200 OK"))
                assertTrue(response.contains("content-security-policy: sandbox allow-scripts"))
                assertTrue(response.contains("access-control-allow-origin: null"))
                assertTrue(response.endsWith("<html>ok</html>"))
            }
            val (method, path, _) = upstream.requests.single()
            assertEquals("GET", method)
            assertEquals("/plugin-api/selkies/s/$token/index?x=1", path)
            val headers = capturedHeaders.get()
            assertEquals("null", headers["origin"])
            assertFalse(headers.containsKey("cookie"))
            assertFalse(headers.containsKey("authorization"))
            assertFalse(headers.containsKey("referer"))
            assertTrue(failures.isEmpty())
        } finally {
            proxy.close()
        }
    }

    @Test
    fun requestOutsideSessionPath_isRefusedWithoutCallingUpstream() {
        val upstream = FakeSelkiesUpstream()
        val proxy = SelkiesLocalProxy(token, upstream, {})
        try {
            Socket("127.0.0.1", proxy.port).use { socket ->
                socket.soTimeout = 3000
                val response = httpRequest(socket, "GET /plugin-api/docker/containers/x HTTP/1.1\r\n\r\n")
                assertTrue(response.startsWith("HTTP/1.1 403 Forbidden"))
            }
            assertTrue(upstream.requests.isEmpty())
        } finally {
            proxy.close()
        }
    }

    @Test
    fun signedOutUpstream_returns401AndReportsSignInAgain() {
        val upstream = FakeSelkiesUpstream()
        upstream.http = { _, _, _, _ ->
            throw SelkiesUpstreamFailure(DesktopFailure(DesktopFailure.Kind.SIGNED_OUT))
        }
        val failures = CopyOnWriteArrayList<DesktopFailure>()
        val proxy = SelkiesLocalProxy(token, upstream, { failures += it })
        try {
            Socket("127.0.0.1", proxy.port).use { socket ->
                socket.soTimeout = 3000
                val response = httpRequest(socket, "GET /plugin-api/selkies/s/$token/ HTTP/1.1\r\n\r\n")
                assertTrue(response.startsWith("HTTP/1.1 401 Unauthorized"))
            }
            assertEquals(DesktopFailure.Kind.SIGNED_OUT, failures.single().kind)
        } finally {
            proxy.close()
        }
    }

    @Test
    fun unreachableUpstream_returns502AndKeepsSafeReason() {
        val upstream = FakeSelkiesUpstream()
        upstream.http = { _, _, _, _ ->
            throw SelkiesUpstreamFailure(
                DesktopFailure(DesktopFailure.Kind.UNREACHABLE, "Off-LAN access requires Tailscale."),
            )
        }
        val failures = CopyOnWriteArrayList<DesktopFailure>()
        val proxy = SelkiesLocalProxy(token, upstream, { failures += it })
        try {
            Socket("127.0.0.1", proxy.port).use { socket ->
                socket.soTimeout = 3000
                val response = httpRequest(socket, "GET /plugin-api/selkies/s/$token/ HTTP/1.1\r\n\r\n")
                assertTrue(response.startsWith("HTTP/1.1 502 Bad Gateway"))
                assertTrue(response.contains("Off-LAN access requires Tailscale."))
            }
            assertEquals(DesktopFailure.Kind.UNREACHABLE, failures.single().kind)
        } finally {
            proxy.close()
        }
    }

    @Test
    fun endedSessionMainPage_reportsSessionEnded() {
        val upstream = FakeSelkiesUpstream()
        upstream.http = { _, _, _, _ ->
            SelkiesUpstreamHttpResponse(
                404, "Not Found", mapOf("content-type" to "text/plain"),
                "This Selkies session has ended. Reopen the tab to start a new one.".toByteArray(),
            )
        }
        val failures = CopyOnWriteArrayList<DesktopFailure>()
        val proxy = SelkiesLocalProxy(token, upstream, { failures += it })
        try {
            Socket("127.0.0.1", proxy.port).use { socket ->
                socket.soTimeout = 3000
                val response = httpRequest(socket, "GET /plugin-api/selkies/s/$token/ HTTP/1.1\r\n\r\n")
                assertTrue(response.startsWith("HTTP/1.1 404 Not Found"))
            }
            assertEquals(DesktopFailure.Kind.SESSION_ENDED, failures.single().kind)
        } finally {
            proxy.close()
        }
    }

    @Test
    fun websocket_bridgesTextBinaryAndClientInput() {
        val upstream = FakeSelkiesUpstream()
        val listenerRef = AtomicReference<SelkiesUpstreamSocketListener>()
        val upstreamSocket = FakeUpstreamSocket()
        upstream.webSocket = { _, _, listener ->
            listenerRef.set(listener)
            listener.onOpen(null)
            upstreamSocket
        }
        val proxy = SelkiesLocalProxy(token, upstream, {})
        try {
            Socket("127.0.0.1", proxy.port).use { socket ->
                socket.soTimeout = 3000
                val key = Base64.getEncoder().encodeToString("desktop-test-nonce".toByteArray())
                val input = socket.getInputStream()
                val output = socket.getOutputStream()
                output.write(
                    (
                        "GET /plugin-ws/selkies/stream?t=$token&p=websockets HTTP/1.1\r\n" +
                            "Host: 127.0.0.1:${proxy.port}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                            "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n"
                        ).toByteArray(Charsets.ISO_8859_1),
                )
                output.flush()
                val headers = readHttpHeaders(input)
                assertTrue(headers.startsWith("HTTP/1.1 101 Switching Protocols"))
                assertTrue(headers.contains("Sec-WebSocket-Accept: ${WebSocketFrames.acceptKey(key)}"))
                val listener = listenerRef.get()
                assertNotNull(listener)
                listener.onText("hello")
                val text = readServerFrame(input)
                assertEquals(WebSocketFrames.OP_TEXT, text.opcode)
                assertEquals("hello", String(text.payload))
                listener.onBinary(byteArrayOf(1, 2, 3))
                val binary = readServerFrame(input)
                assertEquals(WebSocketFrames.OP_BINARY, binary.opcode)
                assertTrue(binary.payload.contentEquals(byteArrayOf(1, 2, 3)))
                writeMaskedFrame(output, WebSocketFrames.OP_TEXT, "{\"click\":1}".toByteArray())
                val deadline = System.currentTimeMillis() + 2000
                while (upstreamSocket.texts.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(20)
                assertEquals(listOf("{\"click\":1}"), upstreamSocket.texts.toList())
                val (_, path, _) = upstream.requests.single()
                assertEquals("/plugin-ws/selkies/stream?t=$token&p=websockets", path)
            }
        } finally {
            proxy.close()
        }
    }

    @Test
    fun close_withNoClientsAndCalledTwice_isIdempotent() {
        val upstream = FakeSelkiesUpstream()
        val proxy = SelkiesLocalProxy(token, upstream, {})
        proxy.close()
        proxy.close()
        assertTrue(upstream.closed)
    }

    @Test
    @Suppress("SwallowedException") // A reset client socket is the expected close result.
    fun close_closesOpenClientSockets() {
        val upstream = FakeSelkiesUpstream()
        val upstreamEntered = CountDownLatch(1)
        val releaseUpstream = CountDownLatch(1)
        upstream.http = { _, _, _, _ ->
            upstreamEntered.countDown()
            try {
                releaseUpstream.await()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            SelkiesUpstreamHttpResponse(200, "OK", emptyMap(), ByteArray(0))
        }
        val proxy = SelkiesLocalProxy(token, upstream, {})
        val socket = Socket("127.0.0.1", proxy.port).apply { soTimeout = 3000 }
        try {
            val request = "GET /plugin-api/selkies/s/$token/ HTTP/1.1\r\nHost: 127.0.0.1:${proxy.port}\r\n\r\n"
            socket.getOutputStream().apply {
                write(request.toByteArray(Charsets.ISO_8859_1))
                flush()
            }
            assertTrue("request did not reach upstream", upstreamEntered.await(5, TimeUnit.SECONDS))
            proxy.close()
            val read = try {
                socket.getInputStream().read()
            } catch (e: SocketException) {
                -1
            }
            assertEquals(-1, read)
            assertTrue(upstream.closed)
        } finally {
            releaseUpstream.countDown()
            runCatching { socket.close() }
        }
    }

    @Test
    fun malformedWebSocketQuery_isRefusedWithAResponseAndNothingThrows() {
        val upstream = FakeSelkiesUpstream()
        val failures = CopyOnWriteArrayList<DesktopFailure>()
        val proxy = SelkiesLocalProxy(token, upstream, { failures += it })
        try {
            Socket("127.0.0.1", proxy.port).use { socket ->
                socket.soTimeout = 3000
                val response = httpRequest(
                    socket,
                    "GET /plugin-ws/selkies/stream?t=% HTTP/1.1\r\n" +
                        "Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGVzdA==\r\n\r\n",
                )
                assertTrue(response.startsWith("HTTP/1.1 403 Forbidden"))
            }
            assertTrue(upstream.requests.isEmpty())
            assertTrue(failures.isEmpty())
        } finally {
            proxy.close()
        }
    }

    @Test
    fun websocketOpenFailure_returns401AndReportsSignedOut() {
        val upstream = FakeSelkiesUpstream()
        upstream.webSocket = { _, _, listener ->
            listener.onFailure(DesktopFailure(DesktopFailure.Kind.SIGNED_OUT))
            FakeUpstreamSocket()
        }
        val failures = CopyOnWriteArrayList<DesktopFailure>()
        val proxy = SelkiesLocalProxy(token, upstream, { failures += it })
        try {
            Socket("127.0.0.1", proxy.port).use { socket ->
                socket.soTimeout = 3000
                val key = Base64.getEncoder().encodeToString("desktop-test-nonce".toByteArray())
                val response = httpRequest(
                    socket,
                    "GET /plugin-ws/selkies/stream?t=$token&p=websockets HTTP/1.1\r\n" +
                        "Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: $key\r\n\r\n",
                )
                assertTrue(response.startsWith("HTTP/1.1 401 Unauthorized"))
            }
            assertEquals(DesktopFailure.Kind.SIGNED_OUT, failures.single().kind)
        } finally {
            proxy.close()
        }
    }
}
