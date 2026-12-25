package com.onyxlens.helix.ui.settings

import com.onyxlens.helix.core.model.HostAppCatalog
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.VirtualDisplayStatus
import com.onyxlens.helix.ui.state.AppListStatus
import com.onyxlens.helix.ui.state.AppPickerState
import com.onyxlens.helix.ui.state.StreamViewportState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamFactsTest {

    private fun ui(
        status: StreamConnectionStatus,
        apps: AppListStatus = AppListStatus.Idle,
        streamsFrom: String = HERE,
    ) = StreamViewportState(
        streamState = StreamConnectionState(status = status, targetHostIp = streamsFrom),
        config = StreamConfig(hostIp = HERE),
        appPicker = AppPickerState(apps),
    )

    @Test
    fun theSummary_isShort() {
        val config = StreamConfig(codec = StreamCodec.H264, resolution = StreamResolution.QHD_1440P)
        assertEquals("H.264, 1440p", streamSummary(config))
        assertEquals("2560 x 1440, 30 Mbps", sizeAndRate(StreamResolution.QHD_1440P, 30_000))
    }

    @Test
    fun aChange_saysWhenItCounts() {
        assertEquals(StreamNow.NOT_RUNNING, streamNow(ui(StreamConnectionStatus.Error, streamsFrom = THERE)))
        assertEquals(StreamNow.RUNNING, streamNow(ui(StreamConnectionStatus.Connected)))
        assertEquals(StreamNow.RUNNING, streamNow(ui(StreamConnectionStatus.Connected, streamsFrom = "")))
        assertEquals(StreamNow.STARTING, streamNow(ui(StreamConnectionStatus.Reconnecting)))
        assertEquals(StreamNow.OTHER_PC, streamNow(ui(StreamConnectionStatus.Connected, streamsFrom = THERE)))
    }

    @Test
    fun forgetPairing_isOnlyOfferedWhileNoSessionRuns() {
        assertTrue(canForgetPairing(StreamConnectionStatus.Disconnected))
        assertTrue(canForgetPairing(StreamConnectionStatus.Error))
        assertTrue(canForgetPairing(StreamConnectionStatus.NotPaired))
        assertFalse(canForgetPairing(StreamConnectionStatus.Connected))
        assertFalse(canForgetPairing(StreamConnectionStatus.Connecting))
        assertFalse(canForgetPairing(StreamConnectionStatus.Pairing))
        assertFalse(canForgetPairing(StreamConnectionStatus.Reconnecting))
    }

    @Test
    fun theVirtualDisplay_isOnlyToldFromAFreshAnswer() {
        fun picker(display: VirtualDisplayStatus, status: AppListStatus = AppListStatus.Loaded) =
            AppPickerState(status, HostAppCatalog(emptyList(), currentGame = 0, virtualDisplay = display))
        val ready = VirtualDisplayStatus(capable = true, driverReady = true, hdrCapable = true)
        assertEquals("Ready, HDR", virtualDisplayWord(picker(ready)))
        assertEquals("Driver not ready", virtualDisplayWord(picker(ready.copy(driverReady = false))))
        assertNull(virtualDisplayWord(picker(VirtualDisplayStatus())))
        assertNull(virtualDisplayWord(picker(ready, AppListStatus.Error)))
        assertNull(virtualDisplayWord(AppPickerState()))
    }

    private companion object {
        const val HERE = "192.0.2.20"
        const val THERE = "192.0.2.21"
    }
}
