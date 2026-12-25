package com.onyxlens.helix.stream

import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.stream.nv.NvGateway
import com.onyxlens.helix.tailnet.HomeTailnetAccess
import com.onyxlens.helix.tailnet.LOOPBACK
import com.onyxlens.helix.tailnet.TAILNET_UNAVAILABLE
import com.onyxlens.helix.tailnet.TailnetAccess
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException

/**
 * The one PC the Tailscale relay ends at. [hostIp] is that PC's address in the host list and [tailnetHost] its
 * tailnet name. Pairing pins are kept per picked host, so the relay may only be used for this PC.
 */
internal data class TailnetStreamTarget(val hostIp: String, val tailnetHost: String, val name: String = "") {
    /** Why [host] cannot be reached over the relay, or null when it is the relay's PC. */
    fun refusal(host: String): String? = when {
        tailnetHost.isBlank() -> TAILNET_UNAVAILABLE
        host.equals(hostIp, ignoreCase = true) || host.equals(tailnetHost, ignoreCase = true) -> null
        hostIp.isBlank() -> "Streaming away from home is not set up. This build needs HELIX_STREAM_HOST."
        else -> "Only ${name.ifBlank { hostIp }} can stream away from home. At home, check that this PC is on."
    }
}

/** The way to the PC could not be opened. [message] is written for the screen. */
internal class StreamRouteException(
    val failure: StreamFailure,
    message: String,
    val loginUrl: String? = null,
    cause: Throwable? = null,
) : IOException(message, cause)

internal class StreamRoutes(
    private val directGateway: NvGateway,
    private val tailnetGateway: NvGateway? = null,
    private val tailnet: TailnetAccess? = null,
    private val tailnetTarget: TailnetStreamTarget? = null,
    private val directProbe: suspend (String, Int) -> Boolean = DualPathMoonlightClient.Companion::probeHostReachable,
) {
    /** See [com.onyxlens.helix.core.stream.MoonlightStreamClient.setAtHomeCheck]. Unknown counts as away. */
    @Volatile
    var atHome: suspend () -> Boolean = { false }

    suspend fun resolve(config: StreamConfig): StreamTransportMode = when {
        config.transportMode != StreamTransportMode.AUTO -> config.transportMode
        directProbe(config.hostIp, config.port) -> StreamTransportMode.DIRECT_UDP
        // The direct way is the one that says "no answer". Tailscale would ask for a sign-in because a PC is off.
        atHome() -> StreamTransportMode.DIRECT_UDP
        else -> StreamTransportMode.TAILNET
    }

    /** See [com.onyxlens.helix.core.stream.StreamReach.answers]. */
    suspend fun answers(config: StreamConfig): Boolean {
        val mode = resolve(config)
        if (mode == StreamTransportMode.DIRECT_UDP) return directProbe(config.hostIp, config.port)
        return try {
            // The relay itself always answers, so the PC behind it has to be asked.
            gateway(mode, config.hostIp).checkPairing(config.hostIp)
            true
        } catch (e: IOException) {
            when (e.toFailure(answered = false)) {
                // Tailscale may only need a moment, and the PC behind it was not asked. See [outOfReach].
                StreamFailure.NO_ANSWER, StreamFailure.TAILSCALE -> false
                // Auto only came here because the direct way is closed, and that may be because the PC is still off.
                StreamFailure.AWAY_FROM_HOME -> config.transportMode != StreamTransportMode.AUTO
                else -> true
            }
        }
    }

    /** See [com.onyxlens.helix.core.stream.StreamReach.outOfReach]. */
    suspend fun outOfReach(config: StreamConfig): Boolean =
        resolve(config) == StreamTransportMode.TAILNET && !opens(config.hostIp)

    private suspend fun opens(hostIp: String): Boolean = try {
        gateway(StreamTransportMode.TAILNET, hostIp)
        true
    } catch (_: StreamRouteException) {
        false
    }

    /** Why [hostIp] cannot be reached over the relay, or null when it can. */
    fun awayRefusal(hostIp: String): String? =
        if (tailnetTarget == null) TAILNET_UNAVAILABLE else tailnetTarget.refusal(hostIp)

    /** The gateway that reaches [hostIp] over [mode]. Throws when the relay would end at a different PC. */
    suspend fun gateway(mode: StreamTransportMode, hostIp: String): NvGateway {
        if (mode != StreamTransportMode.TAILNET) return directGateway
        val access = tailnet
        val gateway = tailnetGateway
        val refusal = awayRefusal(hostIp)
        if (access == null || gateway == null || refusal != null) {
            throw StreamRouteException(StreamFailure.AWAY_FROM_HOME, refusal ?: TAILNET_UNAVAILABLE)
        }
        try {
            access.prepareStream()
        } catch (e: IOException) {
            val loginUrl = (access as? HomeTailnetAccess)?.state?.value?.loginUrl?.takeIf { it.isNotBlank() }
            val failure = if (loginUrl != null) StreamFailure.TAILSCALE_SIGN_IN else StreamFailure.TAILSCALE
            throw StreamRouteException(failure, e.message ?: "Tailscale did not start.", loginUrl, e)
        }
        return gateway
    }

    fun mediaForwards(mode: StreamTransportMode): StreamForwards? =
        tailnet?.takeIf { mode == StreamTransportMode.TAILNET }?.let(::StreamForwards)
}

/** One native session's forwarded ports. Pairing and clipboard listeners belong to the node. */
internal class StreamForwards(private val tailnet: TailnetAccess) {
    private val bound = mutableSetOf<Pair<String, Int>>()

    @Synchronized
    fun bind(protocol: String, port: Int) {
        val key = protocol to port
        if (key in bound) return
        tailnet.openStreamForward(protocol, port)
        bound.add(key)
    }

    fun forwardRtsp(sessionUrl: String): String {
        val url = try {
            URI(sessionUrl)
        } catch (e: URISyntaxException) {
            throw IOException("Host returned an invalid RTSP session URL.", e)
        }
        val port = url.port.takeIf { it > 0 } ?: DEFAULT_RTSP_PORT
        val authority = url.rawAuthority ?: throw IOException("Host returned an invalid RTSP session URL.")
        bind("tcp", port)
        val suffix = sessionUrl.substringAfter("//$authority")
        return "${url.scheme}://$LOOPBACK:$port$suffix"
    }

    @Synchronized
    fun close() {
        for ((protocol, port) in bound) tailnet.closeStreamForward(protocol, port)
        bound.clear()
    }

    private companion object {
        const val DEFAULT_RTSP_PORT = 48010
    }
}
