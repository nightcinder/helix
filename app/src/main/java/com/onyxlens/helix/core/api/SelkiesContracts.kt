package com.onyxlens.helix.core.api

import java.io.Closeable
import kotlinx.serialization.Serializable

/** Answer of `POST /plugin-api/selkies/launch/{hostId}` from Plugin-Selkies 0.1.0. */
@Serializable
data class SelkiesLaunchResult(
    val token: String = "",
    /** The container's own address for Open in browser; unused for files, never opened by Helix. */
    val directUrl: String? = null,
    /** The host has automatic startup on; Helix does not offer container management. */
    val managed: Boolean = false,
)

@Serializable
data class SelkiesCloseResult(
    val closed: Boolean = false,
)

/**
 * Plugin-Selkies 0.1.0 desktop routes used by Helix. Calls go through the shared Termix client so the
 * existing cookies, outpost refresh, Bearer JWT and off-LAN tsnet route apply unchanged.
 */
interface SelkiesApi {
    /** Mints one desktop session for [hostId]. The plugin probes the container first and returns its token. */
    suspend fun launch(hostId: Long): SelkiesLaunchResult

    /** Ends one of the caller's own sessions. Unknown or expired tokens answer `closed: false`. */
    suspend fun close(token: String): SelkiesCloseResult
}

/** The loopback-side handle of one desktop session that the WebView loads. */
interface DesktopProxy : Closeable {
    val token: String
    val pageUrl: String
    val port: Int
}

/** Opens the loopback proxy for a launched token; [onFailure] reports a page/socket failure once. */
fun interface DesktopProxyFactory {
    fun open(token: String, onFailure: (com.onyxlens.helix.core.model.DesktopFailure) -> Unit): DesktopProxy
}
