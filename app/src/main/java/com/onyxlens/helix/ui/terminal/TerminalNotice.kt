package com.onyxlens.helix.ui.terminal

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.terminal.TermixWebSocketTerminalTransport
import java.util.concurrent.TimeUnit

/** What the terminal says while there is no shell to type in. Pure, so it is unit tested without a screen. */
internal data class TerminalNotice(
    val title: String,
    val detail: String? = null,
    val action: TerminalAction? = null,
    /** The key is locked: this fills the panel, because nothing else works until the user signs in. */
    val locked: Boolean = false,
    val busy: Boolean = false,
)

internal enum class TerminalAction(val label: String) {
    RECONNECT("Reconnect"),
    SIGN_IN("Sign in again"),
}

/** The container for a console, the host for SSH. */
internal val TerminalTarget.shortName: String
    get() = when (this) {
        is TerminalTarget.DockerConsole -> containerName.ifBlank { defaultTitle }
        is TerminalTarget.SshHost -> hostName.ifBlank { defaultTitle }
    }

/** [slow] is a connection that takes longer than usual, [unsent] is text that waits in the field. */
internal fun terminalNotice(tab: TerminalTabState, slow: Boolean, unsent: Boolean): TerminalNotice? {
    val name = tab.target.shortName
    val notice = when (tab.state) {
        TerminalConnectionState.Connected -> null
        TerminalConnectionState.Connecting ->
            TerminalNotice("Connecting to $name", slowWords(tab.target).takeIf { slow })
        TerminalConnectionState.Reconnecting -> reconnecting(tab, name)
        TerminalConnectionState.DataExpired -> locked(failed = tab.problem == TerminalProblem.SIGN_IN_FAILED)
        TerminalConnectionState.Error, TerminalConnectionState.Disconnected ->
            TerminalNotice(problemTitle(tab.problem, name), problemDetail(tab), TerminalAction.RECONNECT)
    }
    return if (unsent) notice?.copy(detail = sentences(notice.detail, "What you wrote is still here")) else notice
}

private fun slowWords(target: TerminalTarget): String {
    val limit = TimeUnit.MILLISECONDS.toSeconds(TermixWebSocketTerminalTransport.silenceLimitMs(target))
    return "No answer yet. Helix waits up to $limit seconds for one."
}

private fun locked(failed: Boolean) = TerminalNotice(
    title = "The terminal key is locked",
    detail = if (failed) "The sign-in did not unlock it. Try it again." else "It unlocks when you sign in.",
    action = TerminalAction.SIGN_IN,
    locked = true,
)

private fun reconnecting(tab: TerminalTabState, name: String): TerminalNotice {
    if (tab.problem == TerminalProblem.SIGNING_IN) {
        return TerminalNotice(
            title = "The terminal key is locked",
            detail = "Signing in to unlock it.",
            action = TerminalAction.SIGN_IN,
            locked = true,
            busy = true,
        )
    }
    val tries = TermixWebSocketTerminalTransport.MAX_RECONNECT_ATTEMPTS
    val trying = if (tab.attempt > 0) "Trying again, ${tab.attempt} of $tries" else "Trying again"
    return TerminalNotice(
        problemTitle(tab.problem, name),
        sentences(tab.errorMessage, trying),
        TerminalAction.RECONNECT,
    )
}

private fun problemTitle(problem: TerminalProblem?, name: String): String = when (problem) {
    TerminalProblem.LOST -> "Lost the connection to $name"
    TerminalProblem.REFUSED -> "No shell on $name"
    TerminalProblem.PASSWORD_WANTED -> "$name asks for a password"
    TerminalProblem.PASSPHRASE_WANTED -> "The key for $name needs its passphrase"
    TerminalProblem.CODE_WANTED -> "$name asks for a login code"
    TerminalProblem.LOGIN_METHOD_REFUSED -> "$name does not take this way to log in"
    TerminalProblem.NO_ANSWER -> "$name did not answer"
    TerminalProblem.TERMIX_STEP_WANTED -> "$name needs a step in Termix"
    TerminalProblem.ENDED -> "The session on $name ended"
    TerminalProblem.SHELL_GONE -> "The shell on $name is gone"
    TerminalProblem.TAKEN_OVER -> "The session on $name is open somewhere else"
    else -> "Not connected to $name"
}

private fun problemDetail(tab: TerminalTabState): String? = when (tab.problem) {
    TerminalProblem.PASSWORD_WANTED -> "Helix cannot type it. Store the password for this host in Termix."
    TerminalProblem.PASSPHRASE_WANTED -> "Helix cannot type it. Store the passphrase with the key in Termix."
    TerminalProblem.CODE_WANTED -> "Helix cannot enter a code. Give this host a key in Termix."
    TerminalProblem.LOGIN_METHOD_REFUSED -> "Choose another way to log in to this host in Termix."
    TerminalProblem.TERMIX_STEP_WANTED ->
        sentences(tab.errorMessage, "Open this host once in Termix itself, then reconnect here")
    TerminalProblem.SHELL_GONE -> "It was stopped, or the host closed the connection."
    TerminalProblem.TAKEN_OVER -> "Another client took it over. Reconnect opens a new one here."
    else -> tab.errorMessage?.takeIf { it.isNotBlank() }?.let { sentences(it) }
}

/** Joins what is there into sentences with one full stop each. */
private fun sentences(vararg parts: String?): String? = parts
    .mapNotNull { part -> part?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() } }
    .joinToString(" ") { "$it." }
    .ifEmpty { null }

/** Console tabs go by the container. Two that would look the same show the host as well. */
internal fun terminalTabLabels(tabs: List<TerminalTabState>): Map<String, String> {
    val shared = tabs.groupingBy { shortLabel(it) }.eachCount()
    return tabs.associate { tab ->
        val short = shortLabel(tab)
        tab.id to if (shared.getValue(short) > 1) tab.title else short
    }
}

private fun shortLabel(tab: TerminalTabState): String =
    if (tab.target is TerminalTarget.DockerConsole) tab.target.shortName else tab.title
