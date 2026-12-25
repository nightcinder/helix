package com.onyxlens.helix.terminal

import android.util.Log
import com.onyxlens.helix.api.termixNetworkMessage
import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TermixApiException

internal const val TERMINAL_LOG_TAG = "TermixWsTransport"
internal const val BY_HELIX = "Helix"
internal const val BY_TERMIX = "Termix"

/** What may follow an end without anybody asking for it. */
internal enum class NextStep { NOTHING, TRY_AGAIN, SIGN_IN }

/**
 * Every way in which a terminal connection ends. This list alone decides what the tab says after it and whether Helix
 * opens the next connection by itself. A login that was refused or that waits for the user is never repeated: some
 * hosts lock an account for that.
 */
internal enum class Ending(
    val state: TerminalConnectionState,
    val problem: TerminalProblem?,
    val next: NextStep = NextStep.NOTHING,
) {
    SHELL_ENDED(TerminalConnectionState.Disconnected, TerminalProblem.ENDED),
    SHELL_GONE(TerminalConnectionState.Disconnected, TerminalProblem.SHELL_GONE),
    TAKEN_OVER(TerminalConnectionState.Disconnected, TerminalProblem.TAKEN_OVER),

    REFUSED(TerminalConnectionState.Error, TerminalProblem.REFUSED),

    /** Termix could not reach the host, so no login was tried. After a lost shell this is a part of the loss. */
    UNREACHABLE(TerminalConnectionState.Error, TerminalProblem.REFUSED),
    PASSWORD_WANTED(TerminalConnectionState.Error, TerminalProblem.PASSWORD_WANTED),
    PASSPHRASE_WANTED(TerminalConnectionState.Error, TerminalProblem.PASSPHRASE_WANTED),
    CODE_WANTED(TerminalConnectionState.Error, TerminalProblem.CODE_WANTED),
    LOGIN_METHOD_REFUSED(TerminalConnectionState.Error, TerminalProblem.LOGIN_METHOD_REFUSED),
    TERMIX_STEP_WANTED(TerminalConnectionState.Error, TerminalProblem.TERMIX_STEP_WANTED),

    /** The login may have been tried, so this is not repeated either. */
    NO_ANSWER(TerminalConnectionState.Error, TerminalProblem.NO_ANSWER),

    LOCKED(TerminalConnectionState.DataExpired, null, NextStep.SIGN_IN),
    STILL_LOCKED(TerminalConnectionState.DataExpired, TerminalProblem.SIGN_IN_FAILED),

    LOST(TerminalConnectionState.Error, TerminalProblem.LOST, NextStep.TRY_AGAIN),
    NEVER_CONNECTED(TerminalConnectionState.Error, TerminalProblem.NO_CONNECTION, NextStep.TRY_AGAIN),
}

/** How one connection ended. With [saidBy] the [message] is also printed in the tab, because the user looks there. */
internal data class TerminalEnd(val ending: Ending, val message: String? = null, val saidBy: String? = null) {

    /** "Lost" is only said of a shell that was there, and "still locked" only to a user who has just signed in. */
    fun knowing(hadShell: Boolean, signInAsked: Boolean): TerminalEnd = when {
        ending == Ending.LOST && !hadShell -> copy(ending = Ending.NEVER_CONNECTED)
        ending == Ending.UNREACHABLE && hadShell -> copy(ending = Ending.LOST)
        ending == Ending.LOCKED && signInAsked -> copy(ending = Ending.STILL_LOCKED)
        else -> this
    }
}

/** The socket closed and no frame said why. A clean 1000 counts as lost too (owner decision 2026-11-22). */
internal fun endOfClose(code: Int, reason: String): TerminalEnd =
    if (code == AuthError.WS_CLOSE_DATA_EXPIRED || AuthError.isDataExpiredBody(reason)) {
        TerminalEnd(Ending.LOCKED, reason.ifBlank { AuthError.CODE_DATA_EXPIRED })
    } else {
        TerminalEnd(Ending.LOST, reason.ifBlank { "Termix closed the connection" })
    }

/** The socket broke, or was never opened. [status] is the HTTP answer to the handshake. */
internal fun endOfFailure(tabId: String, error: Throwable, status: Int?): TerminalEnd =
    if (status == HTTP_UNAUTHORIZED || AuthError.isDataExpiredBody(error.message)) {
        TerminalEnd(Ending.LOCKED, error.message?.ifBlank { null } ?: AuthError.CODE_DATA_EXPIRED)
    } else {
        TerminalEnd(Ending.LOST, failureMessage(tabId, error, status), BY_HELIX)
    }

/** What the user reads. The error itself, which can name the server, goes to the device log only. */
private fun failureMessage(tabId: String, error: Throwable, status: Int?): String {
    Log.w(TERMINAL_LOG_TAG, "Terminal connection failed for tab=$tabId, HTTP ${status ?: "none"}", error)
    val refused = status != null && status != HTTP_SWITCHING_PROTOCOLS
    return when {
        refused -> "Termix answered with HTTP $status"
        // These already have words for the user.
        error is TermixApiException -> error.message
        else -> null
    } ?: termixNetworkMessage(error)
}

private const val HTTP_SWITCHING_PROTOCOLS = 101
private const val HTTP_UNAUTHORIZED = 401
