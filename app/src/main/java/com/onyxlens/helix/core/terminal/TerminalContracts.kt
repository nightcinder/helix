package com.onyxlens.helix.core.terminal

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TerminalSessionConfig
import kotlinx.coroutines.flow.Flow

sealed class TerminalEvent {
    abstract val tabId: String

    data class Output(
        override val tabId: String,
        val data: String,
    ) : TerminalEvent()

    data class StateChanged(
        override val tabId: String,
        val state: TerminalConnectionState,
        val sessionId: String? = null,
        /** The reason in words, for the user. */
        val message: String? = null,
        val problem: TerminalProblem? = null,
        /** The number of the automatic try, 0 when none is counted. */
        val attempt: Int = 0,
    ) : TerminalEvent()

    data class Error(
        override val tabId: String,
        val message: String,
        val cause: Throwable? = null,
    ) : TerminalEvent()

    data class DataExpired(
        override val tabId: String,
        val closeCode: Int = 1008,
        val reason: String = "DATA_EXPIRED",
    ) : TerminalEvent()
}

/** What is known about a terminal that has no shell, and the two ways the user can bring it back. */
interface TerminalRecovery {
    /** The last state of an open tab, for a window that opened after it was reported. */
    fun lastState(tabId: String): TerminalEvent.StateChanged? = null

    /** Connects an open tab once more, now. Does nothing while the tab is connecting or connected. */
    suspend fun reconnect(tabId: String) {}

    /** The user signs in to unlock the key. Every locked tab connects again when that works. */
    suspend fun signInAgain() {}
}

/**
 * Multiplexed WebSocket transport contract for Termix SSH terminals (`/plugin-ws/ssh-terminal/terminal`)
 * and Docker container interactive consoles (`/plugin-ws/docker/console`).
 *
 * Implementations must authenticate each WebSocket handshake using a one-time ticket from
 * `POST /users/ws-ticket` passed via `Sec-WebSocket-Protocol: termix.jwt.<ticket>`.
 */
interface TerminalTransport : TerminalRecovery {
    val events: Flow<TerminalEvent>

    suspend fun connect(config: TerminalSessionConfig)

    suspend fun sendInput(tabId: String, data: String)

    /** Like [sendInput], and says whether the connection took the text. True is not proof that the shell got it. */
    suspend fun trySendInput(tabId: String, data: String): Boolean {
        sendInput(tabId, data)
        return true
    }

    suspend fun resize(tabId: String, cols: Int, rows: Int)

    suspend fun attachTmux(tabId: String, session: String)

    suspend fun detachTmux(tabId: String)

    suspend fun disconnect(tabId: String)

    suspend fun disconnectAll() {}

    /** Reconnects active terminal sessions with fresh tickets after a network or route transition. */
    fun onNetworkChanged() {}
}
