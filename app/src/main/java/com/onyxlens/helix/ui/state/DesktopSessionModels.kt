package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Immutable
import com.onyxlens.helix.core.model.DesktopFailure
import com.onyxlens.helix.core.model.TermixApiException

/** One desktop session, keyed by the Termix host that offers it. */
@Immutable
sealed interface DesktopSession {
    val hostId: Long
    val hostName: String

    data class Launching(
        override val hostId: Long,
        override val hostName: String,
        /** An older server token still being closed, kept so a close during launch cannot lose it. */
        val token: String? = null,
    ) : DesktopSession

    data class Ready(
        override val hostId: Long,
        override val hostName: String,
        val token: String,
        val pageUrl: String,
        /** Incremented by Reload after the renderer dies so the WebView is built anew on the same session. */
        val generation: Int = 0,
    ) : DesktopSession

    data class Failed(
        override val hostId: Long,
        override val hostName: String,
        val failure: DesktopFailure,
        /** Kept only so Retry/Close can close the old server session; never shown. */
        val token: String? = null,
        val pageUrl: String? = null,
        val generation: Int = 0,
    ) : DesktopSession
}

@Immutable
data class DesktopUiState(
    val sessions: Map<Long, DesktopSession> = emptyMap(),
    /** The host whose desktop fills the Panels main area. */
    val activeHostId: Long? = null,
) {
    val activeSession: DesktopSession? get() = activeHostId?.let { sessions[it] }
    fun session(hostId: Long?): DesktopSession? = hostId?.let { sessions[it] }
}

internal fun DesktopSession.tokenOrNull(): String? = when (this) {
    is DesktopSession.Ready -> token
    is DesktopSession.Failed -> token
    is DesktopSession.Launching -> token
}

/** Maps a launch failure to Helix's own words; never exposes a container address or raw proxy reply. */
internal fun desktopLaunchFailure(error: Throwable): DesktopFailure = when (error) {
    is TermixApiException.DataExpired, is TermixApiException.Unauthorized ->
        DesktopFailure(DesktopFailure.Kind.SIGNED_OUT)
    is TermixApiException.HttpError -> desktopHttpFailure(error)
    is TermixApiException.NotConfigured ->
        DesktopFailure(DesktopFailure.Kind.UNREACHABLE, "Connect to Termix in Settings to open a desktop")
    is TermixApiException.NetworkError ->
        DesktopFailure(DesktopFailure.Kind.UNREACHABLE, error.message)
    is TermixApiException.ParseError ->
        DesktopFailure(DesktopFailure.Kind.PAGE_FAILED, "Termix sent a desktop reply Helix could not read.")
    else -> DesktopFailure(
        DesktopFailure.Kind.REFUSED,
        userFacingErrorMessage(error) ?: "The desktop could not be opened.",
    )
}

@Suppress("CyclomaticComplexMethod") // One mapping of plugin error codes to safe user words.
private fun desktopHttpFailure(error: TermixApiException.HttpError): DesktopFailure {
    val detail = when (error.errorCode) {
        "not-enabled" -> "The desktop is not turned on for this host in Termix."
        "unauthorized" -> "The desktop host refused its saved login."
        "token-required" -> "The desktop server needs an access token in Termix."
        "websocket-mode-inactive" -> "The desktop server is not in WebSocket mode."
        "not-selkies" -> "The desktop host did not answer as a Selkies desktop."
        "disabled" -> "The desktop plugin is turned off in Termix."
        "too-many-sessions" -> "Too many desktops are open in Termix. Close one and try again."
        "unreachable" -> "The desktop host could not be reached."
        else -> when (error.httpStatus) {
            403 -> "Termix does not allow a desktop connection to this host."
            404 -> "The desktop plugin is not available in Termix."
            400 -> "Termix refused the desktop request."
            502, 504 -> "The desktop host could not be reached."
            503 -> "The desktop plugin is not available in Termix right now."
            else -> "Termix could not open the desktop (HTTP ${error.httpStatus})."
        }
    }
    return DesktopFailure(DesktopFailure.Kind.REFUSED, detail)
}
