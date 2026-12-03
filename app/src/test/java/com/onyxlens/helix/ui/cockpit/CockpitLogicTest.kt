package com.onyxlens.helix.ui.cockpit

import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        assertEquals("desktop · sign-in expired", streamChipLabel("desktop", 0, StreamConnectionStatus.DataExpired))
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
        assertEquals(StatusIcon.TRIANGLE, statusIconFor(StreamConnectionStatus.DataExpired))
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
    fun hostStatusLines() {
        assertEquals("asleep · WOL", hostStatusLine(HostStatus.SLEEPING, null, true))
        assertEquals("offline", hostStatusLine(HostStatus.OFFLINE, null, false))
        assertEquals("load 23%", hostStatusLine(HostStatus.ONLINE, 23.4, false))
        assertEquals("online", hostStatusLine(HostStatus.ONLINE, null, false))
    }

    @Test
    fun usageFractionPrefersCpuAndClamps() {
        assertNull(hostUsageFraction(null, null))
        assertEquals(0.5f, hostUsageFraction(50.0, 90.0)!!, 0.001f)
        assertEquals(0.9f, hostUsageFraction(null, 90.0)!!, 0.001f)
        assertEquals(1f, hostUsageFraction(250.0, null)!!, 0.001f)
    }

    @Test
    fun attentionGroupsDiunAndSkipsInfo() {
        val items = buildAttention(
            listOf(
                alert("a", AlertSource.DIUN, AlertSeverity.INFO),
                alert("b", AlertSource.DIUN, AlertSeverity.INFO),
                alert("c", AlertSource.PROMETHEUS, AlertSeverity.WARNING, "High swap"),
                alert("d", AlertSource.GRAFANA, AlertSeverity.CRITICAL, "Zombie processes"),
                alert("e", AlertSource.UPTIME_KUMA, AlertSeverity.INFO, "FYI"),
            ),
        )
        assertEquals(listOf("Zombie processes", "High swap", "2 image updates"), items.map { it.title })
        assertEquals(2, items.last().count)
    }

    @Test
    fun attentionIsEmptyWhenNothingWrong() {
        assertTrue(buildAttention(emptyList()).isEmpty())
    }

    @Test
    fun stackSummaryAllUpAndPartial() {
        val up = DockerStack(name = "media", serviceCount = 5, runningCount = 5)
        assertEquals("5/5 up", stackSummary(up).label)
        assertTrue(stackSummary(up).allUp)

        val partial = DockerStack(
            name = "net",
            containers = listOf(
                DockerContainer(id = "1", name = "a", state = "running"),
                DockerContainer(id = "2", name = "b", state = "exited"),
            ),
        )
        val s = stackSummary(partial)
        assertEquals(1, s.down)
        assertEquals("1 down · 1/2", s.label)
        assertFalse(s.allUp)
    }

    @Test
    fun mediaModesAndSidePanels() {
        assertEquals(MediaSlotMode.MUSIC, mediaSlotMode(hasVideo = false, watching = true))
        assertEquals(MediaSlotMode.VIDEO_MINI, mediaSlotMode(hasVideo = true, watching = false))
        assertEquals(MediaSlotMode.WATCHING, mediaSlotMode(hasVideo = true, watching = true))
        assertFalse(sidePanelVisible(true, MediaSlotMode.WATCHING))
        assertTrue(sidePanelVisible(true, MediaSlotMode.VIDEO_MINI))
        assertFalse(sidePanelVisible(false, MediaSlotMode.MUSIC))
    }

}
