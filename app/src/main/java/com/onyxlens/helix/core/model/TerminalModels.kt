package com.onyxlens.helix.core.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Immutable
@Serializable
sealed class TerminalTarget {
    abstract val hostId: Long
    abstract val hostName: String

    val defaultTitle: String
        get() = when (this) {
            is SshHost -> {
                val base = hostName.ifBlank { "SSH #$hostId" }
                tmuxSession?.takeIf { it.isNotBlank() }?.let { "$base [$it]" } ?: base
            }
            is DockerConsole -> {
                val containerLabel = containerName.ifBlank { containerId.take(12) }
                val hostLabel = hostName.ifBlank { "host-$hostId" }
                "$containerLabel@$hostLabel"
            }
        }

    @Serializable
    data class SshHost(
        override val hostId: Long,
        override val hostName: String = "",
        val initialPath: String? = null,
        val executeCommand: String? = null,
        val tmuxSession: String? = null,
    ) : TerminalTarget()

    @Serializable
    data class DockerConsole(
        override val hostId: Long,
        override val hostName: String = "",
        val containerId: String,
        val containerName: String = "",
        val shell: String = "/bin/sh",
    ) : TerminalTarget()
}

@Serializable
data class TerminalSize(
    val cols: Int = DEFAULT_COLS,
    val rows: Int = DEFAULT_ROWS,
) {
    companion object {
        const val DEFAULT_COLS = 80
        const val DEFAULT_ROWS = 24
    }
}

@Serializable
data class TerminalSessionConfig(
    val tabId: String,
    val target: TerminalTarget,
    val size: TerminalSize = TerminalSize(),
    val hostIp: String? = null,
    val hostPort: Int = 22,
    val hostUsername: String? = null,
)

@Serializable
enum class TerminalConnectionState {
    Disconnected,
    Connecting,
    Connected,
    Reconnecting,
    DataExpired,
    Error,
}

/** Why a session has no shell. It is recorded where that is known, so nobody has to read it out of a message. */
@Serializable
enum class TerminalProblem {
    /** The shell ran, and then the connection broke. */
    LOST,

    /** The connection was never made: no ticket, no route, or the server closed it at once. */
    NO_CONNECTION,

    /** Termix or the host said no. The message holds their words. */
    REFUSED,
    PASSWORD_WANTED,
    PASSPHRASE_WANTED,
    CODE_WANTED,
    LOGIN_METHOD_REFUSED,

    /** The host took the connection and never gave a shell. */
    NO_ANSWER,

    /** The host needs a step that only Termix's own page has, such as accepting its key or a sign-in in the browser. */
    TERMIX_STEP_WANTED,

    /** The shell itself ended, for example with `exit`. */
    ENDED,

    /** The shell is gone and nobody said why: it was killed, or the host closed the connection. */
    SHELL_GONE,

    /** Another client opened this session. Taking it back would take it away there. */
    TAKEN_OVER,

    /** The key is locked, and Helix is signing in to unlock it. */
    SIGNING_IN,

    /** The user signed in again, and the key is still locked. */
    SIGN_IN_FAILED,
}

@Immutable
@Serializable
data class TerminalTabState(
    val id: String,
    val title: String,
    val target: TerminalTarget,
    val state: TerminalConnectionState = TerminalConnectionState.Disconnected,
    val size: TerminalSize = TerminalSize(),
    val sessionId: String? = null,
    val errorMessage: String? = null,
    val problem: TerminalProblem? = null,
    /** Which automatic try is running or next. 0 when none is counted. */
    val attempt: Int = 0,
)
