package com.onyxlens.helix.selkies

import com.onyxlens.helix.core.model.DesktopFailure
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * One local WebSocket connection from the WebView bridged to Termix's `/plugin-ws/selkies/stream` through the
 * app's shared OkHttp WebSocket. Frames are re-emitted with the same message type (text/binary); the WebView side
 * is a normal RFC 6455 client and the upstream side is OkHttp, so no raw TLS/cookie handling happens here.
 */
internal class WebSocketBridge(
    private val upstream: SelkiesUpstream,
    private val onFailure: (DesktopFailure) -> Unit,
    private val input: InputStream,
    private val output: OutputStream,
    private val socket: Socket,
    private val openTimeoutMs: Long = SelkiesTimeouts.WEBSOCKET_OPEN_MS,
) {
    private val writeLock = Any()
    private val clientClosed = AtomicBoolean(false)
    private val reported = AtomicBoolean(false)
    private val opened = CountDownLatch(1)
    private val handshakeSent = CountDownLatch(1)
    private val isOpen = AtomicBoolean(false)
    private val openFailure = AtomicReference<DesktopFailure?>(null)
    private val protocol = AtomicReference<String?>(null)
    private val upstreamSocket = AtomicReference<SelkiesUpstreamSocket?>(null)
    private val fragments = ByteArrayOutputStream()
    private var fragmentOpcode = WebSocketFrames.OP_BINARY

    @Suppress("LongMethod", "ReturnCount", "TooGenericExceptionCaught", "SwallowedException") // One socket lifecycle.
    fun run(target: String, headers: Map<String, String>, clientKey: String) {
        val listener = UpstreamListener(
            opened = { subprotocol ->
                protocol.set(subprotocol)
                isOpen.set(true)
                opened.countDown()
            },
            message = { opcode, bytes ->
                if (!clientClosed.get() && !reported.get()) writeClient(opcode, bytes)
            },
            ended = { failure ->
                val actual = failure
                    ?: DesktopFailure(DesktopFailure.Kind.CONNECTION_LOST, "The desktop connection closed.")
                if (!isOpen.get()) {
                    openFailure.compareAndSet(null, actual)
                    opened.countDown()
                } else {
                    peerEnded(actual)
                }
            },
        )
        val upstreamResult = try {
            Result.success(upstream.openWebSocket(target, headers, listener))
        } catch (e: SelkiesUpstreamFailure) {
            Result.failure(e)
        } catch (e: IOException) {
            Result.failure(
                SelkiesUpstreamFailure(
                    DesktopFailure(DesktopFailure.Kind.UNREACHABLE, "The desktop connection failed."),
                    e,
                ),
            )
        } catch (e: Exception) {
            Result.failure(
                SelkiesUpstreamFailure(
                    DesktopFailure(DesktopFailure.Kind.CONNECTION_LOST, "The desktop connection failed."),
                    e,
                ),
            )
        }
        val upstreamOrNull = upstreamResult.getOrNull()
        if (upstreamOrNull == null) {
            val failure = (upstreamResult.exceptionOrNull() as? SelkiesUpstreamFailure)?.failure
                ?: DesktopFailure(DesktopFailure.Kind.CONNECTION_LOST, "The desktop connection failed.")
            writeOpenFailure(failure)
            report(failure)
            return
        }
        upstreamSocket.set(upstreamOrNull)
        val answered = opened.await(openTimeoutMs, TimeUnit.MILLISECONDS)
        val failure = openFailure.get() ?: if (!answered) {
            DesktopFailure(DesktopFailure.Kind.UNREACHABLE, "The desktop did not answer.")
        } else {
            null
        }
        if (failure != null) {
            runCatching { upstreamOrNull.cancel() }
            writeOpenFailure(failure)
            report(failure)
            return
        }
        try {
            synchronized(writeLock) {
                HttpWire.writeWebSocketUpgrade(output, WebSocketFrames.acceptKey(clientKey), protocol.get())
            }
        } catch (e: IOException) {
            clientGone()
            return
        }
        handshakeSent.countDown()
        pump()
    }

    private fun writeOpenFailure(failure: DesktopFailure) {
        val code = if (failure.kind == DesktopFailure.Kind.SIGNED_OUT) 401 else 502
        val message = if (code == 401) "Unauthorized" else "Bad Gateway"
        runCatching {
            synchronized(writeLock) {
                HttpWire.writeText(output, code, message, failure.detail ?: "The desktop connection failed.")
            }
        }
    }

    @Suppress("SwallowedException") // A closed local socket ends the bridge.
    private fun pump() {
        while (!clientClosed.get() && !reported.get()) {
            val frame = try {
                WebSocketFrames.readClientFrame(input)
            } catch (e: IOException) {
                null
            }
            if (frame == null) {
                clientGone()
                return
            }
            handleClientFrame(frame)
        }
    }

    private fun handleClientFrame(frame: WebSocketFrame) {
        when (frame.opcode) {
            WebSocketFrames.OP_TEXT,
            WebSocketFrames.OP_BINARY,
            WebSocketFrames.OP_CONTINUATION,
            -> handleData(frame)
            WebSocketFrames.OP_CLOSE -> {
                runCatching { writeClient(WebSocketFrames.OP_CLOSE, frame.payload) }
                clientGone()
            }
            WebSocketFrames.OP_PING -> runCatching { writeClient(WebSocketFrames.OP_PONG, frame.payload) }
            else -> Unit
        }
    }

    @Suppress("ReturnCount")
    private fun handleData(frame: WebSocketFrame) {
        if (frame.opcode != WebSocketFrames.OP_CONTINUATION) {
            fragments.reset()
            fragmentOpcode = frame.opcode
        }
        if (fragments.size() + frame.payload.size > MAX_CLIENT_MESSAGE) {
            report(DesktopFailure(DesktopFailure.Kind.PAGE_FAILED, "The desktop input was too large."))
            return
        }
        fragments.write(frame.payload)
        if (!frame.fin) return
        val message = fragments.toByteArray()
        fragments.reset()
        val upstreamSocket = upstreamSocket.get() ?: return
        if (fragmentOpcode == WebSocketFrames.OP_TEXT) {
            upstreamSocket.sendText(String(message, Charsets.UTF_8))
        } else {
            upstreamSocket.sendBinary(message)
        }
    }

    @Suppress("SwallowedException") // A write failure means the local WebView socket closed.
    private fun writeClient(opcode: Int, payload: ByteArray) {
        if (clientClosed.get() || reported.get()) return
        val ready = runCatching { handshakeSent.await(5, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!ready) return
        try {
            synchronized(writeLock) {
                if (!clientClosed.get() && !reported.get()) {
                    WebSocketFrames.writeServerFrame(output, opcode, payload)
                }
            }
        } catch (e: IOException) {
            clientGone()
        }
    }

    private fun clientGone() {
        if (!clientClosed.compareAndSet(false, true)) return
        runCatching { upstreamSocket.get()?.close(WEBSOCKET_NORMAL_CLOSE, "") }
    }

    private fun peerEnded(failure: DesktopFailure) {
        if (clientClosed.get()) return
        report(failure)
        runCatching { socket.close() }
    }

    private fun report(failure: DesktopFailure) {
        if (!reported.compareAndSet(false, true)) return
        handshakeSent.countDown()
        onFailure(failure)
        runCatching { upstreamSocket.get()?.cancel() }
    }

    private companion object {
        const val MAX_CLIENT_MESSAGE = 8 * 1024 * 1024
        const val WEBSOCKET_NORMAL_CLOSE = 1000
    }
}
