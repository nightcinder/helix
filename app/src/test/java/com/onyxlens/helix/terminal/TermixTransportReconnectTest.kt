package com.onyxlens.helix.terminal

import com.onyxlens.helix.core.api.TermixApi
import com.onyxlens.helix.core.api.WsTicket
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.terminal.TerminalEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.intrinsics.intercepted
import kotlin.coroutines.resumeWithException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class TermixTransportReconnectTest {

    private class FakeSocket(val request: Request, val listener: WebSocketListener) : WebSocket {
        val sent = mutableListOf<String>()
        var closedWith: Pair<Int, String>? = null
        override fun request(): Request = request
        override fun queueSize(): Long = 0
        override fun send(text: String): Boolean { sent += text; return true }
        override fun send(bytes: ByteString): Boolean = true
        override fun close(code: Int, reason: String?): Boolean { closedWith = code to (reason ?: ""); return true }
        override fun cancel() {}
    }

    private class FakeFactory : WebSocket.Factory {
        val sockets = mutableListOf<FakeSocket>()
        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket =
            FakeSocket(request, listener).also { sockets += it }
    }

    private val ticketCounter = AtomicInteger(0)

    private var ticketFailure: TermixApiException? = null
    private var emptyTickets = false

    /** While this is set, a ticket request waits in it for its answer. */
    private var waitingTickets: MutableList<Continuation<WsTicket>>? = null

    private fun fakeApi(): TermixApi =
        Proxy.newProxyInstance(
            TermixApi::class.java.classLoader,
            arrayOf(TermixApi::class.java),
        ) { _, method, args ->
            if (method.name != "createWsTicket") throw UnsupportedOperationException(method.name)
            waitingTickets?.let {
                @Suppress("UNCHECKED_CAST")
                it += (args.last() as Continuation<WsTicket>).intercepted()
                return@newProxyInstance COROUTINE_SUSPENDED
            }
            ticketFailure?.let {
                // Thrown here, the proxy would wrap it.
                @Suppress("UNCHECKED_CAST")
                (args.last() as Continuation<WsTicket>).intercepted().resumeWithException(it)
                return@newProxyInstance COROUTINE_SUSPENDED
            }
            WsTicket(ticket = if (emptyTickets) "" else "ticket-${ticketCounter.incrementAndGet()}")
        } as TermixApi

    private fun response(socket: FakeSocket): Response =
        Response.Builder().request(socket.request).protocol(Protocol.HTTP_1_1).code(101).message("Switching").build()

    private fun sshConfig(tabId: String, tmux: String? = null) = TerminalSessionConfig(
        tabId = tabId,
        target = TerminalTarget.SshHost(hostId = 1, hostName = "core", tmuxSession = tmux),
    )

    private fun TestScope.newTransport(
        factory: FakeFactory,
        reauth: (suspend () -> Boolean)? = null,
    ) = TermixWebSocketTerminalTransport(
        client = factory,
        termixApi = fakeApi(),
        baseUrlProvider = { "https://termix.test" },
        onDataExpiredReauth = reauth,
        scope = backgroundScope,
        clockMs = { currentTime },
    )

    private fun TestScope.collect(transport: TermixWebSocketTerminalTransport): MutableList<TerminalEvent> {
        val events = mutableListOf<TerminalEvent>()
        CoroutineScope(UnconfinedTestDispatcher(testScheduler)).launch { transport.events.toList(events) }
        return events
    }

    @Test
    fun staleSocketCallbacksAreIgnored_andNewSessionKeepsReceivingInput() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory)
        val events = collect(transport)

        transport.connect(sshConfig("tab"))
        transport.connect(sshConfig("tab"))
        assertEquals(2, factory.sockets.size)
        val (old, new) = factory.sockets
        events.clear()

        old.listener.onClosing(old, 1006, "stale")
        old.listener.onClosed(old, 1006, "stale")
        old.listener.onFailure(old, RuntimeException("stale"), null)
        old.listener.onMessage(old, "stale output")
        runCurrent()

        assertTrue("stale socket emitted $events", events.isEmpty())
        new.listener.onMessage(new, """{"type":"connected"}""")
        transport.sendInput("tab", "ls\r")
        assertTrue(new.sent.any { it.contains("\"type\":\"input\"") })
        assertEquals(2, ticketCounter.get())
    }

    @Test
    fun closeIsHandledOncePerSocket() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory)
        val events = collect(transport)
        transport.connect(sshConfig("tab"))
        val ws = factory.sockets.single()
        events.clear()

        ws.listener.onClosing(ws, 1000, "bye")
        ws.listener.onClosed(ws, 1000, "bye")

        assertEquals(
            1,
            events.count { it is TerminalEvent.StateChanged && it.state == TerminalConnectionState.Disconnected },
        )
    }

    @Test
    fun unexpectedFailure_reconnectsWithBackoffAndFreshTicketUntilGivingUp() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory)
        val events = collect(transport)
        transport.connect(sshConfig("tab", tmux = "ops"))

        val expectedDelays = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L)
        expectedDelays.forEachIndexed { index, delayMs ->
            val before = factory.sockets.size
            val last = factory.sockets.last()
            last.listener.onFailure(last, RuntimeException("boom"), null)
            advanceTimeBy(delayMs - 1)
            runCurrent()
            assertEquals("no reconnect before ${delayMs}ms", before, factory.sockets.size)
            advanceTimeBy(1)
            runCurrent()
            assertEquals("reconnect after ${delayMs}ms", before + 1, factory.sockets.size)
            assertEquals("termix.jwt.ticket-${index + 2}", factory.sockets.last().request.header("Sec-WebSocket-Protocol"))
        }
        assertTrue(events.any { it is TerminalEvent.StateChanged && it.state == TerminalConnectionState.Reconnecting })

        // 7th failure: out of attempts
        val last = factory.sockets.last()
        events.clear()
        last.listener.onFailure(last, RuntimeException("boom"), null)
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(7, factory.sockets.size)
        val expectedUrl = "https://termix.test/plugin-ws/ssh-terminal/terminal"
        assertEquals(setOf(expectedUrl), factory.sockets.map { it.request.url.toString() }.toSet())
        assertTrue(events.any { it is TerminalEvent.StateChanged && it.state == TerminalConnectionState.Error })
    }

    @Test
    fun aDroppedConnection_isReportedWithoutTheAddress() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory)
        val events = collect(transport)
        transport.connect(sshConfig("tab"))
        val ws = factory.sockets.single()
        ws.listener.onFailure(ws, java.io.IOException("unexpected end of stream on https://termix.test/..."), null)
        runCurrent()
        assertEquals(
            listOf("The connection to Termix failed"),
            events.filterIsInstance<TerminalEvent.Error>().map { it.message },
        )
        assertFalse(events.filterIsInstance<TerminalEvent.StateChanged>().any { "termix.test" in it.message.orEmpty() })

        advanceTimeBy(1_000)
        runCurrent()
        val next = factory.sockets.last()
        val refusal = okhttp3.Response.Builder().request(next.request).protocol(okhttp3.Protocol.HTTP_1_1)
            .code(502).message("Bad Gateway").build()
        next.listener.onFailure(next, java.net.ProtocolException("Expected HTTP 101 response"), refusal)
        runCurrent()
        assertEquals("Termix answered with HTTP 502", lastError(events))

        // Refused is not the same as dropped after it was open.
        advanceTimeBy(2_000)
        runCurrent()
        val open = factory.sockets.last()
        open.listener.onFailure(open, java.io.IOException("reset by termix.test"), response(open))
        runCurrent()
        assertEquals("The connection to Termix failed", lastError(events))
        val logged = ShadowLog.getLogsForTag("TermixWsTransport").mapNotNull { it.throwable?.message }
        assertTrue("$logged", logged.containsAll(listOf("Expected HTTP 101 response", "reset by termix.test")))
        transport.disconnect("tab")
    }

    /** What the user reads in the tab, one entry per line. */
    private fun TestScope.screenOf(transport: TermixWebSocketTerminalTransport): () -> List<String> {
        val registry = TerminalBufferRegistry(backgroundScope)
        registry.attach(transport, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        return {
            runCurrent()
            // Joined first: a long line wraps at the edge of the screen.
            registry.fullText("tab").replace("\n", "").split("[Helix] ").map { it.trim() }.filter { it.isNotEmpty() }
        }
    }

    @Test
    fun theTabSaysWhyItFailed_onceForTheDropAndOnceAfterTheLastTry() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory)
        val screen = screenOf(transport)
        ticketFailure = TermixApiException.NetworkError("Could not reach Termix", java.io.IOException("no route"))
        transport.connect(sshConfig("tab"))
        assertEquals(listOf("Could not reach Termix"), screen())

        ticketFailure = null
        transport.connect(sshConfig("tab"))
        repeat(7) {
            val ws = factory.sockets.last()
            ws.listener.onFailure(ws, java.io.IOException("reset"), null)
            advanceTimeBy(30_001)
            runCurrent()
        }
        assertEquals(
            listOf(
                "Could not reach Termix",
                "The connection to Termix failed",
                "Reconnect failed after 6 attempts. The connection to Termix failed",
            ),
            screen(),
        )
    }

    @Test
    fun aFailureAfterTheTabClosed_isNotPrinted() = runTest {
        val transport = newTransport(FakeFactory())
        val events = collect(transport)
        val waiting = mutableListOf<Continuation<WsTicket>>()
        waitingTickets = waiting
        backgroundScope.launch { transport.connect(sshConfig("tab")) }
        runCurrent()
        transport.disconnect("tab")
        events.clear()

        waiting.single().resumeWithException(TermixApiException.NetworkError("Could not reach Termix", null))
        runCurrent()
        assertTrue("$events", events.isEmpty())
    }

    @Test
    fun anOldAttemptThatExpiresLate_leavesTheNewConnectionAlone() = runTest {
        val factory = FakeFactory()
        val reauths = AtomicInteger(0)
        val transport = newTransport(factory) { reauths.incrementAndGet(); true }
        val waiting = mutableListOf<Continuation<WsTicket>>()
        waitingTickets = waiting
        backgroundScope.launch { transport.connect(sshConfig("tab")) }
        runCurrent()
        waitingTickets = null
        transport.connect(sshConfig("tab"))
        val open = factory.sockets.single()

        waiting.single().resumeWithException(TermixApiException.DataExpired("DATA_EXPIRED"))
        runCurrent()
        assertEquals(null, open.closedWith)
        assertEquals(0, reauths.get())
        assertEquals(1, factory.sockets.size)
    }

    @Test
    fun aCloseByTheServer_isLoggedWithItsCode() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory)
        transport.connect(sshConfig("tab"))
        val ws = factory.sockets.single()
        ws.listener.onClosed(ws, 1011, "")
        assertTrue(ShadowLog.getLogsForTag("TermixWsTransport").any { "1011" in it.msg })
        transport.disconnect("tab")
    }

    private fun lastError(events: List<TerminalEvent>) = events.filterIsInstance<TerminalEvent.Error>().last().message

    @Test
    fun aTicketThatCannotBeHad_saysWhy_atOnceAndAfterTheLastTry() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory)
        val events = collect(transport)
        val refused = TermixApiException.NetworkError("Could not reach Termix", java.io.IOException("no route"))
        ticketFailure = refused
        transport.connect(sshConfig("tab"))
        runCurrent()
        assertEquals("Could not reach Termix", lastError(events))

        ticketFailure = null
        transport.connect(sshConfig("tab"))
        val ws = factory.sockets.single()
        ticketFailure = refused
        ShadowLog.clear()
        ws.listener.onClosed(ws, 1006, "")
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals("Reconnect failed after 6 attempts. Could not reach Termix", lastError(events))
        assertEquals(6, ShadowLog.getLogsForTag("TermixWsTransport").count { it.throwable === refused })

        ticketFailure = null
        emptyTickets = true
        transport.connect(sshConfig("tab"))
        runCurrent()
        assertEquals("Termix gave no ticket for the terminal", lastError(events))
        assertTrue(ShadowLog.getLogsForTag("TermixWsTransport").any { "empty ws-ticket" in it.msg })
    }

    @Test
    fun aConnectionThatKeepsClosing_saysSoAfterTheLastTry() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory)
        val events = collect(transport)
        transport.connect(sshConfig("tab"))
        repeat(7) {
            val ws = factory.sockets.last()
            ws.listener.onClosed(ws, 1006, "")
            advanceTimeBy(30_001)
            runCurrent()
        }
        assertEquals("Reconnect failed after 6 attempts. Termix closed the connection", lastError(events))
    }

    @Test
    fun disconnectCancelsPendingReconnect() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory)
        transport.connect(sshConfig("tab"))
        val ws = factory.sockets.single()
        ws.listener.onClosed(ws, 1006, "drop")
        transport.disconnect("tab")
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, factory.sockets.size)
    }

    @Test
    fun dataExpired_reauthIsSingleFlightAcrossTabs_thenTabsReconnect() = runTest {
        val factory = FakeFactory()
        val reauthCalls = AtomicInteger(0)
        val transport = newTransport(factory) {
            reauthCalls.incrementAndGet()
            delay(100)
            true
        }
        val events = collect(transport)
        transport.connect(sshConfig("a"))
        transport.connect(sshConfig("b"))
        val (a, b) = factory.sockets

        a.listener.onClosing(a, 1008, "DATA_EXPIRED")
        b.listener.onClosing(b, 1008, "DATA_EXPIRED")
        advanceTimeBy(100)
        runCurrent()

        assertEquals(1, reauthCalls.get())
        assertEquals(4, factory.sockets.size)
        assertTrue(events.none { it is TerminalEvent.DataExpired })

        // Second expiry for the same tab inside 60 s: no loop, DataExpired surfaces.
        val a2 = factory.sockets[2]
        a2.listener.onClosing(a2, 1008, "DATA_EXPIRED")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1, reauthCalls.get())
        assertTrue(events.any { it is TerminalEvent.DataExpired && it.tabId == "a" })
    }

    @Test
    fun dataExpired_reauthFalse_keepsDataExpiredBehaviour() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory) { false }
        val events = collect(transport)
        transport.connect(sshConfig("a"))
        val a = factory.sockets.single()

        a.listener.onClosing(a, 1008, "DATA_EXPIRED")
        runCurrent()

        assertEquals(1, factory.sockets.size)
        assertEquals(1, events.count { it is TerminalEvent.DataExpired })
        assertTrue(
            events.any { it is TerminalEvent.StateChanged && it.state == TerminalConnectionState.DataExpired },
        )
    }

    @Test
    fun cleanRemoteClose1000_reconnects() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory)
        transport.connect(sshConfig("tab", tmux = "ops"))
        val ws = factory.sockets.single()
        ws.listener.onClosed(ws, 1000, "exit")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(2, factory.sockets.size)
        assertEquals("termix.jwt.ticket-2", factory.sockets.last().request.header("Sec-WebSocket-Protocol"))
    }

    @Test
    fun userDisconnect_closesWith1000_andDoesNotReconnect() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory)
        transport.connect(sshConfig("tab"))
        val ws = factory.sockets.single()
        transport.disconnect("tab")
        assertEquals(1000, ws.closedWith?.first)
        // OkHttp still delivers close callbacks for the socket we closed; they must not revive the tab.
        ws.listener.onClosing(ws, 1000, "Client disconnected")
        ws.listener.onClosed(ws, 1000, "Client disconnected")
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, factory.sockets.size)
    }

    @Test
    fun networkChange_reconnectsActiveTabsWithFreshTicketAndPreservesResize_leavingDisconnectedClosed() = runTest {
        val factory = FakeFactory()
        val transport = newTransport(factory)
        val events = collect(transport)

        transport.connect(sshConfig("active", tmux = "ops"))
        transport.connect(sshConfig("closed"))
        transport.resize("active", cols = 140, rows = 42)
        transport.disconnect("closed")
        assertEquals(2, factory.sockets.size)
        val oldActive = factory.sockets[0]
        events.clear()

        transport.onNetworkChanged()
        runCurrent()

        assertEquals(3, factory.sockets.size)
        val newActive = factory.sockets.last()
        assertEquals("termix.jwt.ticket-3", newActive.request.header("Sec-WebSocket-Protocol"))
        assertEquals(1000, oldActive.closedWith?.first)
        assertTrue(
            events.any {
                it is TerminalEvent.StateChanged &&
                    it.tabId == "active" &&
                    it.state == TerminalConnectionState.Reconnecting
            },
        )

        // Old socket callbacks after network change are silently ignored.
        events.clear()
        oldActive.listener.onFailure(oldActive, RuntimeException("old network lost"), null)
        runCurrent()
        assertTrue(events.isEmpty())

        // Opening the new socket re-sends handshake with tmux session and resized dimensions.
        newActive.listener.onOpen(newActive, response(newActive))
        runCurrent()
        assertTrue(
            newActive.sent.any {
                it.contains("\"cols\":140") && it.contains("\"rows\":42") && it.contains("ops")
            },
        )
    }

    @Test
    fun networkChange_whenTicketMintFails_usesExistingExponentialBackoff() = runTest {
        val factory = FakeFactory()
        var failTickets = false
        val api = Proxy.newProxyInstance(
            TermixApi::class.java.classLoader,
            arrayOf(TermixApi::class.java),
        ) { _, method, _ ->
            if (method.name == "createWsTicket") {
                if (failTickets) throw java.io.IOException("network transitioning")
                WsTicket(ticket = "ticket-${ticketCounter.incrementAndGet()}")
            } else {
                throw UnsupportedOperationException(method.name)
            }
        } as TermixApi

        val transport = TermixWebSocketTerminalTransport(
            client = factory,
            termixApi = api,
            baseUrlProvider = { "https://termix.test" },
            scope = backgroundScope,
            clockMs = { currentTime },
        )

        transport.connect(sshConfig("tab"))
        assertEquals(1, factory.sockets.size)

        // Immediately after network switch, ticket mint fails; backoff retries after 1 s, then succeeds at 2 s.
        failTickets = true
        transport.onNetworkChanged()
        runCurrent()
        assertEquals(1, factory.sockets.size)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1, factory.sockets.size)

        failTickets = false
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(2, factory.sockets.size)
        assertEquals("termix.jwt.ticket-2", factory.sockets.last().request.header("Sec-WebSocket-Protocol"))
    }
}
