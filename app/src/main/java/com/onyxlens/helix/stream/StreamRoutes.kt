package com.onyxlens.helix.stream

import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.stream.nv.NvGateway
import com.onyxlens.helix.tailnet.LOOPBACK
import com.onyxlens.helix.tailnet.TAILNET_UNAVAILABLE
import com.onyxlens.helix.tailnet.TailnetAccess
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException

internal class StreamRoutes(
    private val directGateway: NvGateway,
    private val tailnetGateway: NvGateway? = null,
    private val tailnet: TailnetAccess? = null,
    private val directProbe: suspend (String, Int) -> Boolean = DualPathMoonlightClient.Companion::probeHostReachable,
) {
    suspend fun resolve(config: StreamConfig): StreamTransportMode = when {
        config.transportMode != StreamTransportMode.AUTO -> config.transportMode
        directProbe(config.hostIp, config.port) -> StreamTransportMode.DIRECT_UDP
        else -> StreamTransportMode.TAILNET
    }

    suspend fun gateway(mode: StreamTransportMode): NvGateway {
        if (mode != StreamTransportMode.TAILNET) return directGateway
        val access = tailnet ?: throw IOException(TAILNET_UNAVAILABLE)
        val gateway = tailnetGateway ?: throw IOException(TAILNET_UNAVAILABLE)
        access.prepareStream()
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
