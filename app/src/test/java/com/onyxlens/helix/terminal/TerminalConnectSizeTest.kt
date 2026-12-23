package com.onyxlens.helix.terminal

import com.onyxlens.helix.core.api.TermixApi
import com.onyxlens.helix.core.api.WsTicket
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.state.TerminalViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resume

/** The view model and the real transport together: the server must end up with the viewport's size, not 80x24. */
@OptIn(ExperimentalCoroutinesApi::class)
class TerminalConnectSizeTest {

    private class FakeSocket(private val request: Request, val listener: WebSocketListener) : WebSocket {
        val sent = mutableListOf<String>()
        override fun request(): Request = request
        override fun queueSize(): Long = 0
        override fun send(text: String): Boolean = sent.add(text)
        override fun send(bytes: ByteString): Boolean = true
        override fun close(code: Int, reason: String?): Boolean = true
        override fun cancel() = Unit

        fun open() = listener.onOpen(
            this,
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(101).message("Switching").build(),
        )

        /** The size the server ends with: the last one sent from the connect frame onwards. */
        fun serverSize(): Pair<Int, Int> {
            val frames = sent.dropWhile { "connectToHost" !in it }
            fun last(key: String): Int {
                val pattern = Regex(""""$key":(\d+)""")
                return frames.mapNotNull { pattern.find(it) }.last().groupValues[1].toInt()
            }
            return last("cols") to last("rows")
        }
    }

    private class FakeFactory : WebSocket.Factory {
        val sockets = mutableListOf<FakeSocket>()
        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket =
            FakeSocket(request, listener).also { sockets += it }
    }

    private val dispatcher = UnconfinedTestDispatcher()
    private val factory = FakeFactory()
    private var ticketGate = CompletableDeferred<Unit>().apply { complete(Unit) }

    /** `createWsTicket` waits for [ticketGate], like a slow ticket request. */
    @Suppress("UNCHECKED_CAST")
    private fun api(): TermixApi = Proxy.newProxyInstance(
        TermixApi::class.java.classLoader,
        arrayOf(TermixApi::class.java),
    ) { _, method, args ->
        check(method.name == "createWsTicket") { method.name }
        val continuation = args.last() as Continuation<WsTicket>
        val gate = ticketGate
        if (gate.isCompleted) {
            WsTicket(ticket = "ticket")
        } else {
            gate.invokeOnCompletion { continuation.resume(WsTicket(ticket = "ticket")) }
            COROUTINE_SUSPENDED
        }
    } as TermixApi

    private fun TestScope.newViewModel() = TerminalViewModel(
        transport = TermixWebSocketTerminalTransport(
            client = factory,
            termixApi = api(),
            baseUrlProvider = { "https://termix.example.com" },
            scope = backgroundScope,
        ),
        workspaceRepo = FakeWorkspaceTreeRepository(),
        bufferRegistry = TerminalBufferRegistry(CoroutineScope(dispatcher)),
    )

    private val host = TermixHost(id = 1L, name = "core", ip = "192.0.2.10")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun sizeMeasuredWhileConnecting_reachesTheServer() = runTest(dispatcher) {
        val viewModel = newViewModel()
        ticketGate = CompletableDeferred()
        viewModel.openHostSshTab(host)
        viewModel.resize(120, 40)
        ticketGate.complete(Unit)
        advanceUntilIdle()

        factory.sockets.single().open()
        advanceUntilIdle()

        assertEquals(120 to 40, factory.sockets.single().serverSize())
    }

    @Test
    fun aSecondTab_startsAtTheViewportSize() = runTest(dispatcher) {
        val viewModel = newViewModel()
        viewModel.openHostSshTab(host)
        advanceUntilIdle()
        factory.sockets.single().open()
        viewModel.resize(120, 40)
        advanceUntilIdle()

        // The viewport does not change size, so the UI does not report it again.
        viewModel.openHostSshTab(host)
        advanceUntilIdle()
        factory.sockets.last().open()
        advanceUntilIdle()

        assertEquals(2, factory.sockets.size)
        assertEquals(120 to 40, factory.sockets.last().serverSize())
    }
}
