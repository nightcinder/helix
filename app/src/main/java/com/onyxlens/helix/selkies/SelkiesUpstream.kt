package com.onyxlens.helix.selkies

import com.onyxlens.helix.core.model.DesktopFailure
import java.io.Closeable
import java.io.IOException

/** One HTTP answer from Termix through [SelkiesUpstream]. */
internal data class SelkiesUpstreamHttpResponse(
    val code: Int,
    val message: String,
    val headers: Map<String, String>,
    val body: ByteArray,
)

/** A Termix failure the proxy turns into a person-facing desktop failure and, where possible, a reply. */
internal class SelkiesUpstreamFailure(
    val failure: DesktopFailure,
    cause: Throwable? = null,
) : IOException(failure.detail ?: failure.kind.name, cause)

/** The WebSocket side of the upstream Selkies stream. */
internal interface SelkiesUpstreamSocket {
    fun sendText(text: String): Boolean

    fun sendBinary(data: ByteArray): Boolean

    fun close(code: Int = 1000, reason: String = "")

    fun cancel()
}

internal interface SelkiesUpstreamSocketListener {
    fun onOpen(subprotocol: String?)
    fun onText(text: String)
    fun onBinary(data: ByteArray)
    fun onClosing(code: Int, reason: String)
    fun onClosed(code: Int, reason: String)
    fun onFailure(failure: DesktopFailure)
}

/** The Termix connection of one desktop session, backed by the app's shared OkHttp routing and sign-in. */
internal interface SelkiesUpstream : Closeable {
    @Throws(SelkiesUpstreamFailure::class, IOException::class)
    fun execute(
        method: String,
        pathAndQuery: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): SelkiesUpstreamHttpResponse

    @Throws(SelkiesUpstreamFailure::class, IOException::class)
    fun openWebSocket(
        pathAndQuery: String,
        headers: Map<String, String>,
        listener: SelkiesUpstreamSocketListener,
    ): SelkiesUpstreamSocket

    override fun close()
}
