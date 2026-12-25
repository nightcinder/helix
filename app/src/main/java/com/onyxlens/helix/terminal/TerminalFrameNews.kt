package com.onyxlens.helix.terminal

import android.util.Log
import com.onyxlens.helix.core.model.AuthError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What a frame of the server means for the tab. docs/upstream-contracts.md lists the frames and their source. */
internal sealed interface FrameNews {
    data object Nothing : FrameNews
    data object Ping : FrameNews

    data class ShellRuns(val sessionId: String?) : FrameNews

    /** [ofShell] is false for text that no known frame carried. It is shown, and proves nothing. */
    data class Output(val data: String, val ofShell: Boolean = true) : FrameNews

    /** Something went wrong in a shell that goes on. */
    data class Complaint(val words: String) : FrameNews

    data class Ends(val end: TerminalEnd) : FrameNews
}

/** What was known about the connection when the frame came. */
internal data class LineFacts(
    /** The server said that the shell runs. Output alone could also be a login banner. */
    val shellConfirmed: Boolean,
    val console: Boolean,
)

/** What the Docker console sends in an `error` frame while the key is locked (Plugin-Docker 1.5.0). */
private const val KEY_LOCKED_MESSAGE = "Session expired - please log in again"
private val KEY_LOCKED_CODES = setOf(AuthError.CODE_DATA_EXPIRED, "DATA_LOCKED")

private val OUTPUT = setOf("data", "output", "stdout", "stderr", "terminalData")
private val SHELL_RUNS = setOf("connected", "sessionCreated", "sessionAttached", "ready", "attached")

private val LOGIN_PROMPTS = mapOf(
    "password_required" to Ending.PASSWORD_WANTED,
    "passphrase_required" to Ending.PASSPHRASE_WANTED,
    "totp_required" to Ending.CODE_WANTED,
    "totp_retry" to Ending.CODE_WANTED,
    "auth_method_not_available" to Ending.LOGIN_METHOD_REFUSED,
)

/**
 * How Termix words a host that it cannot reach (Plugin-SSH-Terminal 1.4.0 to 1.6.1, `terminal-socket.ts`). It sends
 * them in the same `error` frame as a refused login. Only what surely came before any login is here: a reset or a
 * timeout of the whole connection can also come in the middle of one, and some hosts lock an account for a second try.
 */
private val HOST_UNREACHABLE = listOf(
    "SSH error: Connection refused.",
    "SSH error: Network unreachable.",
    "SSH error: Connection timed out.",
    "SSH error: Could not resolve hostname",
    "SSH error: DNS lookup temporarily failed.",
    "SSH error: connect EHOSTUNREACH",
    "SSH error: connect EHOSTDOWN",
    "SSH error: Connection lost before handshake",
)

internal fun readFrame(text: String, json: Json, facts: LineFacts): FrameNews {
    val trimmed = text.trim()
    if (!trimmed.startsWith("{")) return FrameNews.Output(text, ofShell = false)
    return try {
        val obj = json.parseToJsonElement(trimmed).jsonObject
        val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
        when (type) {
            "ping" -> FrameNews.Ping
            "error" -> readError(obj, trimmed, facts)
            in OUTPUT -> FrameNews.Output(extractOutputData(obj))
            in SHELL_RUNS -> FrameNews.ShellRuns(frameSessionId(obj))
            else -> (endOfShell(type, obj, facts) ?: loginStep(type, obj, facts))?.let(FrameNews::Ends)
                ?: FrameNews.Nothing
        }
    } catch (e: IllegalArgumentException) {
        // Broken JSON, or a field that is no text.
        Log.w(TERMINAL_LOG_TAG, "Unreadable terminal frame, shown as it is", e)
        FrameNews.Output(text, ofShell = false)
    }
}

private fun readError(obj: JsonObject, whole: String, facts: LineFacts): FrameNews {
    val words = frameErrorText(obj) ?: whole
    val locked = words == KEY_LOCKED_MESSAGE || AuthError.isDataExpiredBody(words) ||
        frameErrorCode(obj) in KEY_LOCKED_CODES
    return when {
        locked -> FrameNews.Ends(TerminalEnd(Ending.LOCKED, words))
        facts.shellConfirmed -> FrameNews.Complaint(words)
        HOST_UNREACHABLE.any(words::startsWith) ->
            FrameNews.Ends(TerminalEnd(Ending.UNREACHABLE, words, BY_TERMIX))
        else -> FrameNews.Ends(TerminalEnd(Ending.REFUSED, words, BY_TERMIX))
    }
}

/** The socket stays open after each of these, and Termix drops what is typed into it. */
private fun endOfShell(type: String, obj: JsonObject, facts: LineFacts): TerminalEnd? = when (type) {
    "session_ended", "exit" -> TerminalEnd(Ending.SHELL_ENDED, exitWords(obj))
    "closed" -> TerminalEnd(Ending.SHELL_ENDED, frameMessage(obj))
    "sessionTerminatedByOwner" -> TerminalEnd(Ending.SHELL_ENDED, obj["reason"]?.jsonPrimitive?.contentOrNull)
    "sessionTakenOver" -> TerminalEnd(Ending.TAKEN_OVER, frameMessage(obj))
    "sessionExpired" -> TerminalEnd(Ending.REFUSED, frameMessage(obj) ?: "That session is gone", BY_TERMIX)
        .takeIf { !facts.shellConfirmed }
    "disconnected" -> endOfDisconnected(obj, facts)
    else -> null
}

private fun endOfDisconnected(obj: JsonObject, facts: LineFacts): TerminalEnd {
    val message = frameMessage(obj)
    return when {
        // The console sends this for every end of its shell, and its words do not say which it was.
        facts.console -> TerminalEnd(Ending.SHELL_ENDED)
        !facts.shellConfirmed ->
            TerminalEnd(Ending.REFUSED, message ?: "The host closed the connection", BY_TERMIX)
        // Without an exit code: the shell was killed, or the host closed the connection. Termix's own page stops here.
        obj["graceful"]?.jsonPrimitive?.contentOrNull == "true" -> TerminalEnd(Ending.SHELL_GONE, message)
        else -> TerminalEnd(Ending.LOST, message ?: "Termix lost the host", BY_TERMIX)
    }
}

private fun exitWords(obj: JsonObject): String? {
    val code = (obj["code"] ?: obj["exitCode"])?.jsonPrimitive?.contentOrNull
    return if (code == null || code == "0") null else "Exit code $code"
}

/** Helix cannot answer these, so the connection ends here. */
private fun loginStep(type: String, obj: JsonObject, facts: LineFacts): TerminalEnd? {
    val prompt = LOGIN_PROMPTS[type]
    return when {
        facts.shellConfirmed -> null
        prompt != null -> TerminalEnd(
            prompt,
            "Host asks for $type" + (frameMessage(obj)?.let { ": $it" } ?: "") +
                ". Helix cannot answer interactive SSH prompts; give this host key or stored-password auth in Termix.",
            BY_TERMIX,
        )
        else -> termixStep(type, obj)?.let { TerminalEnd(Ending.TERMIX_STEP_WANTED, it, BY_TERMIX) }
    }
}

/** Steps for Termix's own page. A new kind of `..._required` is one as well: the server waits for an answer. */
private fun termixStep(type: String, obj: JsonObject): String? = when {
    type == "host_key_verification_required" -> "The key of this host is new and has to be accepted"
    type == "host_key_changed" -> "The key of this host has changed"
    type == "access_required" -> frameMessage(obj) ?: "Access to this host has to be requested"
    type.endsWith("_auth_required") || type.endsWith("_check_required") ->
        frameMessage(obj) ?: "This host needs a sign-in in the browser"
    type.endsWith("_required") -> frameMessage(obj) ?: "Termix asks for $type"
    else -> null
}
