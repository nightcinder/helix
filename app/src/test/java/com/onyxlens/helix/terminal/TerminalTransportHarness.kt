package com.onyxlens.helix.terminal

import com.onyxlens.helix.core.api.TermixApi
import com.onyxlens.helix.core.api.WsTicket
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.terminal.TerminalEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.IOException
import java.lang.reflect.Proxy
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resume

/** A socket the test plays the server for. */
internal class ScriptedSocket(private val request: Request, private val listener: WebSocketListener) : WebSocket {
    val sent = mutableListOf<String>()
    var closed = false
    var taking = true

    override fun request(): Request = request
    override fun queueSize(): Long = 0
    override fun send(text: String): Boolean = taking && sent.add(text)
    override fun send(bytes: ByteString): Boolean = taking
    override fun close(code: Int, reason: String?): Boolean {
        closed = true
        return true
    }
    override fun cancel() = Unit

    fun open() = listener.onOpen(
        this,
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(101).message("Switching").build(),
    )

    fun says(frame: String) = listener.onMessage(this, frame)

    fun shell() {
        open()
        says("""{"type":"connected","data":{"shell":"sh"}}""")
    }

    fun refuses(words: String) = says("""{"type":"error","message":"$words"}""")

    fun closes(code: Int = 1000, reason: String = "") = listener.onClosed(this, code, reason)

    /** With [status] the server answered the handshake with that instead of a socket. */
    fun breaks(status: Int? = null) = listener.onFailure(
        this,
        IOException("reset"),
        status?.let { Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(it).message("No").build() },
    )
}

/** The real transport with a scripted server, on the clock of [test]. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class TerminalTransportHarness(test: TestScope, signIn: (suspend () -> Boolean)? = null) {
    val sockets = mutableListOf<ScriptedSocket>()
    val events = mutableListOf<TerminalEvent>()

    /** While this is set, a ticket request waits for it. */
    var ticketGate: CompletableDeferred<Unit>? = null
    var ticketFails = false

    val transport = TermixWebSocketTerminalTransport(
        client = WebSocket.Factory { request, listener -> ScriptedSocket(request, listener).also { sockets += it } },
        termixApi = api(),
        baseUrlProvider = { "https://termix.example.com" },
        onDataExpiredReauth = signIn,
        scope = test.backgroundScope,
        clockMs = { test.currentTime },
    )

    init {
        CoroutineScope(UnconfinedTestDispatcher(test.testScheduler)).launch { transport.events.toList(events) }
    }

    fun states(tabId: String = TAB): List<TerminalEvent.StateChanged> =
        events.filterIsInstance<TerminalEvent.StateChanged>().filter { it.tabId == tabId }

    fun last(tabId: String = TAB): TerminalEvent.StateChanged = states(tabId).last()

    suspend fun connect(tabId: String = TAB, console: Boolean = false): ScriptedSocket {
        val target = if (console) {
            TerminalTarget.DockerConsole(hostId = 1, hostName = "core", containerId = "c1", containerName = "web")
        } else {
            TerminalTarget.SshHost(hostId = 1, hostName = "core")
        }
        transport.connect(TerminalSessionConfig(tabId, target))
        return sockets.last()
    }

    @Suppress("UNCHECKED_CAST")
    private fun api(): TermixApi = Proxy.newProxyInstance(
        TermixApi::class.java.classLoader,
        arrayOf(TermixApi::class.java),
    ) { _, method, args ->
        check(method.name == "createWsTicket") { method.name }
        val gate = ticketGate ?: return@newProxyInstance WsTicket(ticket = if (ticketFails) "" else "ticket")
        val waiting = args.last() as Continuation<WsTicket>
        gate.invokeOnCompletion { waiting.resume(WsTicket(ticket = "ticket")) }
        COROUTINE_SUSPENDED
    } as TermixApi

    companion object {
        const val TAB = "tab"
    }
}
