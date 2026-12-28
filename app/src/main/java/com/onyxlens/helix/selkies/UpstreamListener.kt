package com.onyxlens.helix.selkies

import com.onyxlens.helix.core.model.DesktopFailure

/** Listener adapter from the upstream socket to [WebSocketBridge], keeping the bridge's function count small. */
internal class UpstreamListener(
    private val opened: (String?) -> Unit,
    private val message: (Int, ByteArray) -> Unit,
    private val ended: (DesktopFailure?) -> Unit,
) : SelkiesUpstreamSocketListener {
    override fun onOpen(subprotocol: String?) = opened(subprotocol)
    override fun onText(text: String) = message(WebSocketFrames.OP_TEXT, text.toByteArray(Charsets.UTF_8))
    override fun onBinary(data: ByteArray) = message(WebSocketFrames.OP_BINARY, data)
    override fun onClosing(code: Int, reason: String) =
        ended(DesktopFailure(DesktopFailure.Kind.CONNECTION_LOST, "The desktop connection closed."))
    override fun onClosed(code: Int, reason: String) = ended(null)
    override fun onFailure(failure: DesktopFailure) = ended(failure)
}
