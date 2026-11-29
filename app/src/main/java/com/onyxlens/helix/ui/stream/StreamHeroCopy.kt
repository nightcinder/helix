package com.onyxlens.helix.ui.stream

import com.onyxlens.helix.core.model.StreamConnectionStatus

/**
 * What the launch card says for one stream state. [title] is the only required line; [detail] adds a mapped error
 * under it; [primaryLabel] is the Primary button text, or null when the state has no primary action.
 */
data class StreamHeroCopy(
    val title: String,
    val detail: String? = null,
    val primaryLabel: String? = null,
)

/**
 * Pure copy for the launch card. No marketing line, no placeholder telemetry. [host] is the one shared host name
 * (null when none is picked), [app] the selected app title, [stage] the client's connect stage text.
 * [needsPairing] is true when the host has no pairing yet, so the primary action pairs first.
 */
fun streamHeroCopy(
    status: StreamConnectionStatus,
    host: String?,
    app: String?,
    stage: String?,
    error: String?,
    reauthenticating: Boolean = false,
    needsPairing: Boolean = false,
): StreamHeroCopy {
    val hostName = host?.takeIf { it.isNotBlank() }
    val appName = app?.takeIf { it.isNotBlank() }
    val hostAndApp = listOfNotNull(hostName, appName).joinToString(" · ")
    return when (status) {
        StreamConnectionStatus.Disconnected, StreamConnectionStatus.NotPaired -> when {
            hostName == null -> StreamHeroCopy(title = "Choose a host")
            else -> StreamHeroCopy(
                title = hostAndApp,
                detail = error?.takeIf { it.isNotBlank() },
                primaryLabel = if (needsPairing || status == StreamConnectionStatus.NotPaired) "Pair and start" else "Start stream",
            )
        }
        StreamConnectionStatus.Pairing ->
            StreamHeroCopy(title = "Enter this PIN in Sunshine on ${hostName ?: "the host"}")
        StreamConnectionStatus.Connecting ->
            StreamHeroCopy(title = stage?.takeIf { it.isNotBlank() } ?: "Connecting to ${hostName ?: "the host"}")
        StreamConnectionStatus.Reconnecting ->
            StreamHeroCopy(title = "Reconnecting to ${hostName ?: "the host"}")
        StreamConnectionStatus.DataExpired ->
            if (reauthenticating) {
                StreamHeroCopy(title = "Signing in...")
            } else {
                StreamHeroCopy(title = "Sign in again to stream", primaryLabel = "Retry")
            }
        StreamConnectionStatus.Error ->
            StreamHeroCopy(title = mapStreamError(error, hostName), primaryLabel = "Retry")
        // Streaming is running in Moonlight / Artemis; the card only offers the way back.
        StreamConnectionStatus.Connected ->
            StreamHeroCopy(title = "Streaming in Artemis")
    }
}

/** Turns raw client error text into one sentence naming the host; unknown text passes through untouched. */
fun mapStreamError(raw: String?, host: String?): String {
    val text = raw?.lineSequence()?.firstOrNull()?.trim().orEmpty()
    if (text.isEmpty()) return "Stream failed"
    val name = host?.takeIf { it.isNotBlank() } ?: "The host"
    val lower = text.lowercase()
    return when {
        "refused" in lower -> "$name refused the connection"
        "timed out" in lower || "timeout" in lower -> "$name did not respond"
        "unknownhost" in lower || "unable to resolve" in lower || "no address associated" in lower -> "Cannot find $name"
        "unreachable" in lower || "no route" in lower -> "Cannot reach $name"
        else -> text
    }
}
