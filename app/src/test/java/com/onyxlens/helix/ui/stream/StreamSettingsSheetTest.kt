package com.onyxlens.helix.ui.stream

import com.onyxlens.helix.core.model.StreamConnectionStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamSettingsSheetTest {

    @Test
    fun forgetPairing_isOnlyOfferedWhileNoSessionRuns() {
        assertTrue(canForgetPairing(StreamConnectionStatus.Disconnected))
        assertTrue(canForgetPairing(StreamConnectionStatus.Error))
        assertFalse(canForgetPairing(StreamConnectionStatus.Connected))
        assertFalse(canForgetPairing(StreamConnectionStatus.Connecting))
        assertFalse(canForgetPairing(StreamConnectionStatus.Pairing))
    }
}
