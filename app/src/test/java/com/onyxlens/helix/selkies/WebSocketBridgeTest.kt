package com.onyxlens.helix.selkies

import com.onyxlens.helix.core.model.DesktopFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

class WebSocketBridgeTest {
    private val token = "a".repeat(43)
    private val target = "/plugin-ws/selkies/stream?t=$token&p=websockets"

    @Test
    fun handshakeAnsweringWithinOpenTimeout_opensTheClientSocket() {
        val upstream = FakeSelkiesUpstream()
        val listenerRef = AtomicReference<SelkiesUpstreamSocketListener>()
        val upstreamSocket = FakeUpstreamSocket()
        upstream.webSocket = { _, _, listener ->
            listenerRef.set(listener)
            upstreamSocket
        }
        val output = ByteArrayOutputStream()
        val socket = Socket()
        val bridge = WebSocketBridge(
            upstream = upstream,
            onFailure = {},
            input = ByteArrayInputStream(ByteArray(0)),
            output = output,
            socket = socket,
            openTimeoutMs = 1_000L,
        )
        val responder = Thread {
            Thread.sleep(80)
            listenerRef.get().onOpen(null)
        }
        responder.start()
        try {
            bridge.run(target, emptyMap(), "dGVzdA==")
        } finally {
            responder.join()
            socket.close()
        }
        assertTrue(output.toString(Charsets.UTF_8.name()).startsWith("HTTP/1.1 101 Switching Protocols"))
    }

    @Test
    fun handshakeNeverAnswers_endsAtOpenTimeoutWith502AndReportsUnreachable() {
        val upstream = FakeSelkiesUpstream()
        val upstreamSocket = FakeUpstreamSocket()
        upstream.webSocket = { _, _, _ -> upstreamSocket }
        val failures = CopyOnWriteArrayList<DesktopFailure>()
        val output = ByteArrayOutputStream()
        val socket = Socket()
        val bridge = WebSocketBridge(
            upstream = upstream,
            onFailure = { failures += it },
            input = ByteArrayInputStream(ByteArray(0)),
            output = output,
            socket = socket,
            openTimeoutMs = 80L,
        )
        try {
            bridge.run(target, emptyMap(), "dGVzdA==")
        } finally {
            socket.close()
        }
        assertTrue(output.toString(Charsets.UTF_8.name()).startsWith("HTTP/1.1 502 Bad Gateway"))
        assertEquals(DesktopFailure.Kind.UNREACHABLE, failures.single().kind)
        assertTrue(upstreamSocket.cancelled)
    }
}
