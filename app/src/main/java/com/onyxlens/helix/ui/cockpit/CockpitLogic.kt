package com.onyxlens.helix.ui.cockpit

import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode

/** Pure cockpit presentation logic shared by the dock, Workspace panel and media slot (unit tested). */

// ---------------------------------------------------------------------------------------------
// Stream status chip
// ---------------------------------------------------------------------------------------------

enum class ChipTone { GOOD, WARN, BAD, IDLE }

fun streamChipTone(status: StreamConnectionStatus): ChipTone = when (status) {
    StreamConnectionStatus.Connected -> ChipTone.GOOD
    StreamConnectionStatus.Connecting,
    StreamConnectionStatus.Reconnecting,
    StreamConnectionStatus.Pairing,
    -> ChipTone.WARN
    StreamConnectionStatus.DataExpired, StreamConnectionStatus.Error -> ChipTone.BAD
    StreamConnectionStatus.NotPaired, StreamConnectionStatus.Disconnected -> ChipTone.IDLE
}

/** Separator between host and state in the status chip label. */
private const val CHIP_SEP = " · "

/** Icon shape carries the state, so it never relies on colour alone: filled dot, spinner, hollow ring, triangle. */
enum class StatusIcon { FILLED_DOT, SPINNER, HOLLOW, TRIANGLE }

fun statusIconFor(status: StreamConnectionStatus): StatusIcon = when (status) {
    StreamConnectionStatus.Connected -> StatusIcon.FILLED_DOT
    StreamConnectionStatus.Connecting,
    StreamConnectionStatus.Reconnecting,
    StreamConnectionStatus.Pairing,
    -> StatusIcon.SPINNER
    StreamConnectionStatus.DataExpired, StreamConnectionStatus.Error -> StatusIcon.TRIANGLE
    StreamConnectionStatus.NotPaired, StreamConnectionStatus.Disconnected -> StatusIcon.HOLLOW
}

/** The state as one lower-case word or phrase, used in the chip label and the popover. */
fun statusWord(status: StreamConnectionStatus): String = when (status) {
    StreamConnectionStatus.Connected -> "streaming"
    StreamConnectionStatus.Connecting -> "connecting"
    StreamConnectionStatus.Reconnecting -> "reconnecting"
    StreamConnectionStatus.Pairing -> "pairing"
    StreamConnectionStatus.NotPaired -> "not paired"
    StreamConnectionStatus.DataExpired -> "sign-in expired"
    StreamConnectionStatus.Error -> "error"
    StreamConnectionStatus.Disconnected -> "idle"
}

/**
 * "<host> · <state>" (middle dot separator). While streaming the state is replaced by the live values that exist (fps, then latency), so the
 * chip doubles as the HUD readout; with no sample yet it says "streaming". Nothing is ever shown as "--".
 */
fun streamChipLabel(hostName: String?, rttMs: Int, status: StreamConnectionStatus, fps: Double = 0.0): String {
    val host = hostName?.takeIf { it.isNotBlank() } ?: "No host"
    if (status != StreamConnectionStatus.Connected) return host + CHIP_SEP + statusWord(status)
    val live = listOfNotNull(
        fps.takeIf { it > 0.0 }?.let { "${it.toInt()} fps" },
        rttMs.takeIf { it > 0 }?.let { "$it ms" },
    )
    return (listOf(host) + live.ifEmpty { listOf(statusWord(status)) }).joinToString(CHIP_SEP)
}

/** One labelled row of the status popover. */
data class ChipField(val label: String, val value: String)

/**
 * Rows of the status chip popover. Status is always there; every other row appears only when its value is real:
 * no host/app picked, network still checking, transport/codec before a stream runs, or a zero sample means "omit",
 * never "--".
 */
fun chipPopoverFields(
    host: String?,
    app: String?,
    network: String?,
    status: StreamConnectionStatus,
    transport: StreamTransportMode,
    codec: StreamCodec,
    telemetry: StreamTelemetry,
): List<ChipField> = buildList {
    host?.takeIf { it.isNotBlank() }?.let { add(ChipField("Host", it)) }
    app?.takeIf { it.isNotBlank() }?.let { add(ChipField("App", it)) }
    add(ChipField("Status", statusWord(status)))
    network?.takeIf { it.isNotBlank() }?.let { add(ChipField("Network", it)) }
    if (status == StreamConnectionStatus.Connected) {
        when (transport) {
            StreamTransportMode.DIRECT_UDP -> add(ChipField("Transport", "Direct UDP"))
            StreamTransportMode.WEBSOCKET_443 -> add(ChipField("Transport", "WebSocket 443"))
            StreamTransportMode.EXTERNAL_NATIVE -> add(ChipField("Transport", "Artemis"))
            StreamTransportMode.AUTO -> Unit
        }
        if (transport != StreamTransportMode.EXTERNAL_NATIVE) add(ChipField("Codec", codec.name))
        telemetry.fps.takeIf { it > 0.0 }?.let { add(ChipField("FPS", it.toInt().toString())) }
        telemetry.bitrateKbps.takeIf { it > 0 }?.let { add(ChipField("Mbps", "%.1f".format(it / 1000.0))) }
        telemetry.rttMs.takeIf { it > 0 }?.let { add(ChipField("RTT", "$it ms")) }
    }
}

/** The Wake bolt is only for hosts that are down; hosts that are up (or still unknown) never show it. */
fun showWakeBolt(status: HostStatus): Boolean = status == HostStatus.OFFLINE || status == HostStatus.SLEEPING

// ---------------------------------------------------------------------------------------------
// Workspace: host cards, attention list, stack rows
// ---------------------------------------------------------------------------------------------

/** One status line for a host card, e.g. "load 12%", "asleep · WOL", "offline". */
fun hostStatusLine(status: HostStatus, cpuPercent: Double?, wolCapable: Boolean): String = when (status) {
    HostStatus.SLEEPING -> if (wolCapable) "asleep · WOL" else "asleep"
    HostStatus.OFFLINE -> if (wolCapable) "off · WOL" else "offline"
    HostStatus.DEGRADED -> cpuPercent?.let { "degraded · load ${it.toInt()}%" } ?: "degraded"
    HostStatus.ONLINE -> cpuPercent?.let { "load ${it.toInt()}%" } ?: "online"
    HostStatus.UNKNOWN -> "checking"
}

/** Fraction (0..1) for the thin usage bar: CPU first, memory as a fallback, null when nothing is known. */
fun hostUsageFraction(cpuPercent: Double?, memoryPercent: Double?): Float? {
    val pct = cpuPercent ?: memoryPercent ?: return null
    return (pct / 100.0).coerceIn(0.0, 1.0).toFloat()
}

data class AttentionItem(
    val id: String,
    val title: String,
    val detail: String?,
    val severity: AlertSeverity,
    /** Number of underlying alerts folded into this row (Diun updates are grouped). */
    val count: Int = 1,
)

/**
 * Only problem items for the "Needs attention" list: critical/warning alerts one row each, all Diun image
 * updates folded into a single row. Plain INFO alerts are left to the full alerts view.
 */
fun buildAttention(alerts: List<MonitoringAlert>, limit: Int = 4): List<AttentionItem> {
    val diun = alerts.filter { it.source == AlertSource.DIUN }
    val problems = alerts
        .filter { it.source != AlertSource.DIUN && it.severity != AlertSeverity.INFO }
        .sortedBy { if (it.severity == AlertSeverity.CRITICAL) 0 else 1 }
        .map { alert ->
            AttentionItem(
                id = alert.id,
                title = alert.title,
                detail = alert.targetHostName ?: alert.instance,
                severity = alert.severity,
            )
        }
    val grouped = if (diun.isEmpty()) {
        emptyList()
    } else {
        listOf(
            AttentionItem(
                id = "diun-updates",
                title = if (diun.size == 1) "1 image update" else "${diun.size} image updates",
                detail = "Diun",
                severity = AlertSeverity.INFO,
                count = diun.size,
            ),
        )
    }
    return (problems + grouped).take(limit)
}

data class StackSummary(val label: String, val running: Int, val total: Int) {
    val down: Int get() = (total - running).coerceAtLeast(0)
    val allUp: Boolean get() = total > 0 && down == 0
}

fun stackSummary(stack: DockerStack): StackSummary {
    val total = if (stack.serviceCount > 0) stack.serviceCount else stack.containers.size
    val running = if (stack.serviceCount > 0) stack.runningCount else stack.containers.count { it.isRunning }
    val summary = StackSummary(label = "", running = running.coerceAtMost(total), total = total)
    val label = when {
        total == 0 -> "empty"
        summary.allUp -> "$total/$total up"
        else -> "${summary.down} down · ${summary.running}/$total"
    }
    return summary.copy(label = label)
}

// ---------------------------------------------------------------------------------------------
// Media slot state
// ---------------------------------------------------------------------------------------------

enum class MediaSlotMode {
    /** A: compact now-playing bar plus source chips. */
    MUSIC,

    /** C: small 16:9 video window with controls below. */
    VIDEO_MINI,

    /** B: video takes the centre slot, the Moonlight stream moves to the small slot. */
    WATCHING,
}

fun mediaSlotMode(hasVideo: Boolean, watching: Boolean): MediaSlotMode = when {
    !hasVideo -> MediaSlotMode.MUSIC
    watching -> MediaSlotMode.WATCHING
    else -> MediaSlotMode.VIDEO_MINI
}

/** Terminal and Workspace step aside while the video owns the centre slot (state B). */
fun sidePanelVisible(requested: Boolean, mode: MediaSlotMode): Boolean =
    requested && mode != MediaSlotMode.WATCHING

