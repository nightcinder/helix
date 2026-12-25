package com.onyxlens.helix.ui.settings

import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.ui.state.AppListStatus
import com.onyxlens.helix.ui.state.AppPickerState
import com.onyxlens.helix.ui.state.StreamViewportState

private const val KILO = 1000

/** The ways to the PC that can be picked, in display order. */
internal val STREAM_PATHS = listOf(
    StreamTransportMode.AUTO to "Automatic",
    StreamTransportMode.DIRECT_UDP to "Direct",
    StreamTransportMode.TAILNET to "Tailscale",
)

internal val StreamCodec.label: String get() = if (this == StreamCodec.H264) "H.264" else name

internal fun sizeAndRate(resolution: StreamResolution, kbps: Int): String =
    "${resolution.width} x ${resolution.height}, ${kbps / KILO} Mbps"

internal fun streamSummary(config: StreamConfig): String =
    "${config.codec.label}, ${config.resolution.label.substringBefore(" (")}"

/** What a change to the stream settings meets. */
internal enum class StreamNow(val note: String? = null) {
    NOT_RUNNING,
    RUNNING("The stream is running. A change here restarts it right away."),
    STARTING("The stream is starting. A change here counts from the next start."),

    /** The client has one stream for all windows, and a change here would pull it over to the PC of this window. */
    OTHER_PC("Another window streams from another PC. These can be changed when that stream has ended."),
}

internal fun streamNow(ui: StreamViewportState): StreamNow {
    val stream = ui.streamState
    return when {
        stream.status !in UNDER_WAY -> StreamNow.NOT_RUNNING
        stream.targetHostIp.isNotBlank() && stream.targetHostIp != ui.config.hostIp -> StreamNow.OTHER_PC
        stream.status == StreamConnectionStatus.Connected -> StreamNow.RUNNING
        else -> StreamNow.STARTING
    }
}

private val UNDER_WAY = setOf(
    StreamConnectionStatus.Connecting,
    StreamConnectionStatus.Pairing,
    StreamConnectionStatus.Connected,
    StreamConnectionStatus.Reconnecting,
)

/** The forget-pairing action only makes sense while no session is running or starting. */
internal fun canForgetPairing(status: StreamConnectionStatus): Boolean = status !in UNDER_WAY

/** What the PC said about its virtual display in the last answer, or null when it has none or did not answer. */
internal fun virtualDisplayWord(picker: AppPickerState): String? {
    val display = picker.catalog?.virtualDisplay?.takeIf { it.capable && picker.status == AppListStatus.Loaded }
    return when {
        display == null -> null
        !display.driverReady -> "Driver not ready"
        display.hdrCapable -> "Ready, HDR"
        else -> "Ready"
    }
}
