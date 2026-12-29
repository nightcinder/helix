package com.onyxlens.helix.ui.cockpit

import com.onyxlens.helix.core.model.HostStatus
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
    StreamConnectionStatus.Error -> ChipTone.BAD
    StreamConnectionStatus.NotPaired, StreamConnectionStatus.Disconnected -> ChipTone.IDLE
}

/** Separator between host and state in the status chip label. */
private const val CHIP_SEP = " · "

/** Three digits, for frames and for milliseconds. */
private const val WIDEST_NUMBER = 888

/** Icon shape carries the state, so it never relies on colour alone: filled dot, spinner, hollow ring, triangle. */
enum class StatusIcon { FILLED_DOT, SPINNER, HOLLOW, TRIANGLE }

fun statusIconFor(status: StreamConnectionStatus): StatusIcon = when (status) {
    StreamConnectionStatus.Connected -> StatusIcon.FILLED_DOT
    StreamConnectionStatus.Connecting,
    StreamConnectionStatus.Reconnecting,
    StreamConnectionStatus.Pairing,
    -> StatusIcon.SPINNER
    StreamConnectionStatus.Error -> StatusIcon.TRIANGLE
    StreamConnectionStatus.NotPaired, StreamConnectionStatus.Disconnected -> StatusIcon.HOLLOW
}

/** The state as one lower-case word or phrase, used in the chip label and the popover. */
fun statusWord(status: StreamConnectionStatus): String = when (status) {
    StreamConnectionStatus.Connected -> "streaming"
    StreamConnectionStatus.Connecting -> "connecting"
    StreamConnectionStatus.Reconnecting -> "reconnecting"
    StreamConnectionStatus.Pairing -> "pairing"
    StreamConnectionStatus.NotPaired -> "not paired"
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

/**
 * The longest label the chip can have while it streams, or while it does not. The dock keeps this much room for it, so
 * that new numbers do not make its other labels come and go.
 */
fun widestChipLabel(hostName: String?, status: StreamConnectionStatus): String =
    if (status == StreamConnectionStatus.Connected) {
        streamChipLabel(hostName, WIDEST_NUMBER, status, WIDEST_NUMBER.toDouble())
    } else {
        streamChipLabel(hostName, 0, StreamConnectionStatus.Reconnecting)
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
            StreamTransportMode.TAILNET -> add(ChipField("Transport", "Tailscale"))
            StreamTransportMode.AUTO -> Unit
        }
        add(ChipField("Codec", codec.name))
        telemetry.fps.takeIf { it > 0.0 }?.let { add(ChipField("FPS", it.toInt().toString())) }
        telemetry.bitrateKbps.takeIf { it > 0 }?.let { add(ChipField("Mbps", "%.1f".format(it / 1000.0))) }
        telemetry.rttMs.takeIf { it > 0 }?.let { add(ChipField("RTT", "$it ms")) }
    }
}

/** The Wake bolt is only for hosts that are down; hosts that are up (or still unknown) never show it. */
fun showWakeBolt(status: HostStatus): Boolean = status == HostStatus.OFFLINE || status == HostStatus.SLEEPING

// ---------------------------------------------------------------------------------------------
// Media slot state
// ---------------------------------------------------------------------------------------------

enum class MediaSlotMode {
    /** A: compact now-playing bar plus source chips. */
    MUSIC,

    /** C: small 16:9 video window with controls below. */
    VIDEO_MINI,

    /** B: enlarged video takes the centre slot, replacing the centre panel while it holds it. */
    WATCHING,
}

fun mediaSlotMode(hasVideo: Boolean, watching: Boolean): MediaSlotMode = when {
    // An enlarged video stays where it is when it is paused.
    watching -> MediaSlotMode.WATCHING
    !hasVideo -> MediaSlotMode.MUSIC
    else -> MediaSlotMode.VIDEO_MINI
}

/** Terminal and Workspace stay open or hidden by their own state, also while the video owns the centre slot. */
fun sidePanelVisible(requested: Boolean): Boolean = requested

/** On Aura the video holds the centre when the user enlarged it or it swapped in by itself during a stream. */
fun videoInCentre(watching: Boolean, videoSwap: Boolean): Boolean = watching || videoSwap

/**
 * On Aura media offers Enlarge in the compact slot, and Shrink in the centre unless the video swapped in by itself.
 * While a Moonlight stream runs the compact panel offers no takeover, so both keep running side by side.
 */
fun mediaCanResize(placement: MediaPlacement, videoSwap: Boolean, streamUnderWay: Boolean = false): Boolean =
    (placement == MediaPlacement.COMPACT || !videoSwap) &&
        !(streamUnderWay && placement == MediaPlacement.COMPACT)

