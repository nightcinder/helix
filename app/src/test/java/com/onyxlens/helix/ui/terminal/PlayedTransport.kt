package com.onyxlens.helix.ui.terminal

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.core.terminal.TerminalTransport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/** A transport that says what the test tells it to say, and remembers what it was asked for. */
internal class PlayedTransport : TerminalTransport {
    private val shared = MutableSharedFlow<TerminalEvent>(extraBufferCapacity = 64)
    override val events: Flow<TerminalEvent> = shared

    val sent = mutableListOf<Pair<String, String>>()
    val tmux = mutableListOf<String>()
    val reconnected = mutableListOf<String>()
    var signIns = 0

    /** False for a connection that no longer takes text. */
    var taking = true
    private val states = mutableMapOf<String, TerminalEvent.StateChanged>()

    fun says(
        tabId: String,
        state: TerminalConnectionState,
        problem: TerminalProblem? = null,
        message: String? = null,
        attempt: Int = 0,
    ) {
        val change = TerminalEvent.StateChanged(tabId, state, null, message, problem, attempt)
        states[tabId] = change
        check(shared.tryEmit(change))
    }

    fun prints(tabId: String, text: String) = check(shared.tryEmit(TerminalEvent.Output(tabId, text)))

    override fun lastState(tabId: String): TerminalEvent.StateChanged? = states[tabId]

    override suspend fun connect(config: TerminalSessionConfig) =
        says(config.tabId, TerminalConnectionState.Connecting)

    override suspend fun reconnect(tabId: String) {
        reconnected += tabId
    }

    override suspend fun signInAgain() {
        signIns++
    }

    override suspend fun sendInput(tabId: String, data: String) {
        trySendInput(tabId, data)
    }

    override suspend fun trySendInput(tabId: String, data: String): Boolean {
        if (taking) sent += tabId to data
        return taking
    }

    override suspend fun resize(tabId: String, cols: Int, rows: Int) = Unit
    override suspend fun attachTmux(tabId: String, session: String) {
        tmux += session
    }
    override suspend fun detachTmux(tabId: String) = Unit
    override suspend fun disconnect(tabId: String) = says(tabId, TerminalConnectionState.Disconnected)
}
