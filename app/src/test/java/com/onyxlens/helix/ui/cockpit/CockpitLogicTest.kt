package com.onyxlens.helix.ui.cockpit

import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CockpitLogicTest {

    private fun alert(id: String, source: AlertSource, severity: AlertSeverity, title: String = id) =
        MonitoringAlert(id = id, source = source, severity = severity, title = title, summary = "", targetHostName = "server")

    @Test
    fun chipLabelShowsHostAndLatencyWhenConnected() {
        assertEquals("desktop · 14 ms", streamChipLabel("desktop", 14, StreamConnectionStatus.Connected))
        assertEquals("desktop · streaming", streamChipLabel("desktop", 0, StreamConnectionStatus.Connected))
        assertEquals("desktop · 60 fps · 8 ms", streamChipLabel("desktop", 8, StreamConnectionStatus.Connected, fps = 60.0))
        assertEquals("desktop · connecting", streamChipLabel("desktop", 0, StreamConnectionStatus.Connecting))
        assertEquals("No host · idle", streamChipLabel(null, 0, StreamConnectionStatus.Disconnected))
    }

    @Test
    fun chipIconShapeCarriesState() {
        assertEquals(StatusIcon.FILLED_DOT, statusIconFor(StreamConnectionStatus.Connected))
        assertEquals(StatusIcon.SPINNER, statusIconFor(StreamConnectionStatus.Connecting))
        assertEquals(StatusIcon.SPINNER, statusIconFor(StreamConnectionStatus.Reconnecting))
        assertEquals(StatusIcon.SPINNER, statusIconFor(StreamConnectionStatus.Pairing))
        assertEquals(StatusIcon.HOLLOW, statusIconFor(StreamConnectionStatus.Disconnected))
        assertEquals(StatusIcon.HOLLOW, statusIconFor(StreamConnectionStatus.NotPaired))
        assertEquals(StatusIcon.TRIANGLE, statusIconFor(StreamConnectionStatus.Error))
    }

    @Test
    fun popoverOmitsEveryMissingValue() {
        val fields = chipPopoverFields(
            host = null, app = " ", network = null,
            status = StreamConnectionStatus.Disconnected,
            transport = StreamTransportMode.AUTO, codec = StreamCodec.HEVC, telemetry = StreamTelemetry(),
        )
        assertEquals(listOf(ChipField("Status", "idle")), fields)
    }

    @Test
    fun popoverShowsOnlyRealTelemetryWhileStreaming() {
        val fields = chipPopoverFields(
            host = "desktop", app = "Desktop", network = "LAN",
            status = StreamConnectionStatus.Connected,
            transport = StreamTransportMode.DIRECT_UDP, codec = StreamCodec.AV1,
            telemetry = StreamTelemetry(fps = 59.6, bitrateKbps = 0, rttMs = 8),
        )
        assertEquals(
            listOf(
                ChipField("Host", "desktop"), ChipField("App", "Desktop"), ChipField("Status", "streaming"),
                ChipField("Network", "LAN"), ChipField("Transport", "Direct UDP"), ChipField("Codec", "AV1"),
                ChipField("FPS", "59"), ChipField("RTT", "8 ms"),
            ),
            fields,
        )
    }

    @Test
    fun popoverHidesTransportAndCodecBeforeAStreamRuns() {
        val fields = chipPopoverFields(
            host = "desktop", app = null, network = "WAN",
            status = StreamConnectionStatus.Connecting,
            transport = StreamTransportMode.DIRECT_UDP, codec = StreamCodec.HEVC,
            telemetry = StreamTelemetry(fps = 30.0),
        )
        assertEquals(listOf("Host", "Status", "Network"), fields.map { it.label })
    }

    @Test
    fun wakeBoltOnlyForHostsThatAreDown() {
        assertTrue(showWakeBolt(HostStatus.OFFLINE))
        assertTrue(showWakeBolt(HostStatus.SLEEPING))
        assertFalse(showWakeBolt(HostStatus.ONLINE))
        assertFalse(showWakeBolt(HostStatus.DEGRADED))
        assertFalse(showWakeBolt(HostStatus.UNKNOWN))
    }

    @Test
    fun chipToneFollowsConnectionStatus() {
        assertEquals(ChipTone.GOOD, streamChipTone(StreamConnectionStatus.Connected))
        assertEquals(ChipTone.WARN, streamChipTone(StreamConnectionStatus.Reconnecting))
        assertEquals(ChipTone.BAD, streamChipTone(StreamConnectionStatus.Error))
        assertEquals(ChipTone.IDLE, streamChipTone(StreamConnectionStatus.NotPaired))
    }

    @Test
    fun mediaModesAndSidePanels() {
        // An enlarged video stays where it is when it is paused.
        assertEquals(MediaSlotMode.WATCHING, mediaSlotMode(hasVideo = false, watching = true))
        assertEquals(MediaSlotMode.MUSIC, mediaSlotMode(hasVideo = false, watching = false))
        assertEquals(MediaSlotMode.VIDEO_MINI, mediaSlotMode(hasVideo = true, watching = false))
        assertEquals(MediaSlotMode.WATCHING, mediaSlotMode(hasVideo = true, watching = true))
        assertFalse(sidePanelVisible(true, MediaSlotMode.WATCHING))
        assertTrue(sidePanelVisible(true, MediaSlotMode.VIDEO_MINI))
        assertFalse(sidePanelVisible(false, MediaSlotMode.MUSIC))
    }

}
