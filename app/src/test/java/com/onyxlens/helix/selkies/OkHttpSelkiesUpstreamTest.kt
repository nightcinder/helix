package com.onyxlens.helix.selkies

import com.onyxlens.helix.core.model.DesktopFailure
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class OkHttpSelkiesUpstreamTest {
    private lateinit var server: MockWebServer
    private lateinit var upstream: OkHttpSelkiesUpstream

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val base = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .writeTimeout(2, TimeUnit.SECONDS)
            .build()
        upstream = OkHttpSelkiesUpstream(
            client = SelkiesTimeouts.proxyClient(base),
            baseUrlProvider = { server.url("/").toString() },
            isAuthHost = { host -> host == "auth.example.com" },
        )
    }

    @After
    fun tearDown() {
        upstream.close()
        server.shutdown()
    }

    @Test
    fun httpRequest_forwardsMethodPathHeadersAndStripsCookiesAndSetCookie() {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .addHeader("Content-Type", "text/plain")
                .addHeader("Set-Cookie", "termix_session=secret; Path=/")
                .setBody("ok"),
        )
        val response = upstream.execute(
            method = "POST",
            pathAndQuery = "/plugin-api/selkies/s/token/index?x=1",
            headers = mapOf(
                "origin" to "null",
                "user-agent" to "HelixTest",
                "sec-websocket-key" to "skip-me",
            ),
            body = "{}".toByteArray(),
        )
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/plugin-api/selkies/s/token/index?x=1", recorded.path)
        assertEquals("null", recorded.getHeader("Origin"))
        assertEquals("HelixTest", recorded.getHeader("User-Agent"))
        assertEquals(null, recorded.getHeader("Sec-WebSocket-Key"))
        assertEquals("{}", recorded.body.readUtf8())
        assertEquals(200, response.code)
        assertEquals("ok", String(response.body, Charsets.UTF_8))
        assertEquals("text/plain", response.headers["content-type"])
        assertFalse(response.headers.containsKey("set-cookie"))
    }

    @Test
    fun http401_andDataExpiredBody_mapToSignedOut() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        assertFailure(DesktopFailure.Kind.SIGNED_OUT) {
            upstream.execute("GET", "/plugin-api/selkies/s/token/", emptyMap(), null)
        }

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"error":"DATA_EXPIRED"}"""))
        assertFailure(DesktopFailure.Kind.SIGNED_OUT) {
            upstream.execute("GET", "/plugin-api/selkies/s/token/", emptyMap(), null)
        }
    }

    @Test
    fun httpAuthRedirect_mapsToSignedOut() {
        server.enqueue(
            MockResponse().setResponseCode(302)
                .addHeader("Location", "https://auth.example.com/if/flow/passkey"),
        )
        assertFailure(DesktopFailure.Kind.SIGNED_OUT) {
            upstream.execute("GET", "/plugin-api/selkies/s/token/", emptyMap(), null)
        }
    }

    @Test
    fun http404And502_passThroughForTheProxyToMap() {
        server.enqueue(
            MockResponse().setResponseCode(404)
                .setBody("This Selkies session has ended. Reopen the tab to start a new one."),
        )
        val notFound = upstream.execute("GET", "/plugin-api/selkies/s/token/", emptyMap(), null)
        assertEquals(404, notFound.code)
        assertTrue(String(notFound.body, Charsets.UTF_8).startsWith("This Selkies session has ended."))

        server.enqueue(MockResponse().setResponseCode(502).setBody("Bad Gateway"))
        val gateway = upstream.execute("GET", "/plugin-api/selkies/s/token/", emptyMap(), null)
        assertEquals(502, gateway.code)
    }

    @Test
    fun webSocket401_404_502AndRedirect_mapThroughUpstreamFailures() {
        assertEquals(
            DesktopFailure.Kind.SIGNED_OUT,
            awaitWebSocketFailure(
                MockResponse().setResponseCode(401),
                "/plugin-ws/selkies/stream?t=token&p=websockets",
            ).kind,
        )
        assertEquals(
            DesktopFailure.Kind.SESSION_ENDED,
            awaitWebSocketFailure(
                MockResponse().setResponseCode(404),
                "/plugin-ws/selkies/stream?t=token&p=websockets",
            ).kind,
        )
        assertEquals(
            DesktopFailure.Kind.UNREACHABLE,
            awaitWebSocketFailure(
                MockResponse().setResponseCode(502),
                "/plugin-ws/selkies/stream?t=token&p=websockets",
            ).kind,
        )
        assertEquals(
            DesktopFailure.Kind.SIGNED_OUT,
            awaitWebSocketFailure(
                MockResponse().setResponseCode(302)
                    .addHeader("Location", "https://auth.example.com/login"),
                "/plugin-ws/selkies/stream?t=token&p=websockets",
            ).kind,
        )
    }

    @Test
    fun webSocketDisconnect_mapsToUnreachable() {
        val failure = awaitWebSocketFailure(
            MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START),
            "/plugin-ws/selkies/stream?t=token&p=websockets",
        )
        assertEquals(DesktopFailure.Kind.UNREACHABLE, failure.kind)
    }

    @Test
    fun webSocketUpgrade_opensAndCarriesText() {
        val clientGotMessage = CountDownLatch(1)
        val serverClosed = CountDownLatch(1)
        val received = AtomicReference<String>()
        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send("hello from termix")
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(1000, null)
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        serverClosed.countDown()
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        serverClosed.countDown()
                    }
                },
            ),
        )
        val openLatch = CountDownLatch(1)
        val openProtocol = AtomicReference<String>()
        val listener = object : SelkiesUpstreamSocketListener {
            override fun onOpen(subprotocol: String?) {
                openProtocol.set(subprotocol)
                openLatch.countDown()
            }

            override fun onText(text: String) {
                received.set(text)
                clientGotMessage.countDown()
            }

            override fun onBinary(data: ByteArray) = Unit
            override fun onClosing(code: Int, reason: String) = Unit
            override fun onClosed(code: Int, reason: String) = Unit
            override fun onFailure(failure: DesktopFailure) = openLatch.countDown()
        }
        val socket = upstream.openWebSocket(
            "/plugin-ws/selkies/stream?t=token&p=websockets",
            emptyMap(),
            listener,
        )
        assertTrue(openLatch.await(5, TimeUnit.SECONDS))
        assertTrue(clientGotMessage.await(5, TimeUnit.SECONDS))
        assertNotNull(openProtocol.get() ?: "opened")
        assertEquals("hello from termix", received.get())
        socket.close()
        assertTrue("server WebSocket did not close", serverClosed.await(5, TimeUnit.SECONDS))
        assertEquals("/plugin-ws/selkies/stream?t=token&p=websockets", server.takeRequest().path)
    }

    @Test
    fun close_whileSocketRemovedConcurrently_doesNotThrow() {
        val socketsField = OkHttpSelkiesUpstream::class.java.getDeclaredField("sockets")
        socketsField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val sockets = socketsField.get(upstream) as MutableSet<WebSocket>
        val probe = object : WebSocket {
            override fun request(): Request = error("unused")
            override fun queueSize(): Long = 0L
            override fun send(text: String): Boolean = false
            override fun send(bytes: ByteString): Boolean = false
            override fun close(code: Int, reason: String?): Boolean = false
            override fun cancel() = Unit
        }
        sockets.add(probe)
        val stop = AtomicBoolean(false)
        val remover = Thread {
            while (!stop.get()) {
                sockets.remove(probe)
                sockets.add(probe)
            }
        }
        remover.start()
        try {
            repeat(20_000) {
                upstream.close()
                sockets.add(probe)
            }
        } finally {
            stop.set(true)
            remover.join()
            sockets.remove(probe)
        }
    }

    private fun awaitWebSocketFailure(response: MockResponse, path: String): DesktopFailure {
        server.enqueue(response)
        val done = CountDownLatch(1)
        val failureRef = AtomicReference<DesktopFailure>()
        val listener = object : SelkiesUpstreamSocketListener {
            override fun onOpen(subprotocol: String?) = done.countDown()
            override fun onText(text: String) = Unit
            override fun onBinary(data: ByteArray) = Unit
            override fun onClosing(code: Int, reason: String) = Unit
            override fun onClosed(code: Int, reason: String) = done.countDown()
            override fun onFailure(failure: DesktopFailure) {
                failureRef.set(failure)
                done.countDown()
            }
        }
        upstream.openWebSocket(path, emptyMap(), listener)
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertNotNull("expected a WebSocket failure", failureRef.get())
        return failureRef.get()
    }

    private fun assertFailure(expected: DesktopFailure.Kind, block: () -> Unit) {
        try {
            block()
            throw AssertionError("expected SelkiesUpstreamFailure")
        } catch (e: SelkiesUpstreamFailure) {
            assertEquals(expected, e.failure.kind)
        }
    }
}
