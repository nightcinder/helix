package com.onyxlens.helix.ui.stream

import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.StreamViewportState

/** The settings of the stream that is under way, else those [picked] for the next one. */
internal fun StreamConnectionState.settingsInUse(picked: StreamConfig): StreamConfig =
    session?.takeIf { isStreamUnderWay(this) } ?: picked

/** The name of the PC that streams, else of the picked one. Null while there is none. */
internal fun StreamUiState.pcInUse(): String? {
    val inUse = streamState.settingsInUse(config)
    return if (inUse.hostIp == config.hostIp) hostName else inUse.hostName ?: inUse.hostIp
}

/** A stream is only shown in the place of its own PC. A window where nobody picked one shows any stream. */
internal fun anotherPcStreams(ui: StreamViewportState): Boolean =
    ui.selectedHost != null && ui.streamState.isFromAnotherPcThan(ui.config.hostIp)

/** Something is under way, and not from the PC at [address]. */
internal fun StreamConnectionState.isFromAnotherPcThan(address: String): Boolean =
    status.isUnderWay && session != null && session.hostIp != address
