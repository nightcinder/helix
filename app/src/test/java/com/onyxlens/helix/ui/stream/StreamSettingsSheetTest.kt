package com.onyxlens.helix.ui.stream

import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.WebSocketCapabilityStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamSettingsSheetTest {

    @Test
    fun wsProbeCaption_isSilentUntilAProbeRuns() {
        assertNull(wsProbeCaption(WebSocketCapabilityStatus.Unknown))
    }

    @Test
    fun wsProbeCaption_describesEachProbeResult() {
        assertEquals("WS 443: probing...", wsProbeCaption(WebSocketCapabilityStatus.Checking))
        assertEquals("WS 443: auth required", wsProbeCaption(WebSocketCapabilityStatus.AuthRequired))
        assertEquals("WS 443: available (proxy)", wsProbeCaption(WebSocketCapabilityStatus.Available(hostName = "proxy")))
        assertEquals("WS 443: available", wsProbeCaption(WebSocketCapabilityStatus.Available(hostName = null)))
        assertEquals("WS 443: blocked", wsProbeCaption(WebSocketCapabilityStatus.Unavailable("blocked")))
    }

    @Test
    fun forgetPairing_isOnlyOfferedWhileNoSessionRuns() {
        assertTrue(canForgetPairing(StreamConnectionStatus.Disconnected))
        assertTrue(canForgetPairing(StreamConnectionStatus.Error))
        assertFalse(canForgetPairing(StreamConnectionStatus.Connected))
        assertFalse(canForgetPairing(StreamConnectionStatus.Connecting))
        assertFalse(canForgetPairing(StreamConnectionStatus.Pairing))
    }
}
