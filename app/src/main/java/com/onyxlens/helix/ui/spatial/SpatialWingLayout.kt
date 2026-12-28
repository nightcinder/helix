package com.onyxlens.helix.ui.spatial

import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.ui.stream.isInAppStreaming

/** Full Space wing panels turn toward the viewer by this many degrees (the left wing +, the right wing -). */
internal const val WING_YAW_DEGREES = 15f

/** Size of a wing, and of the centre panel while no stream runs. */
internal const val WING_WIDTH_DP = 660
internal const val WING_HEIGHT_DP = 680

private const val STREAM_HEIGHT_DP = 780
private const val STREAM_MIN_WIDTH_DP = 1120
private const val STREAM_MAX_WIDTH_DP = 1680

/** A video that is watched is 16:9. */
private const val VIDEO_WIDTH_PARTS = 16
private const val VIDEO_HEIGHT_PARTS = 9

internal data class CentreSize(val widthDp: Int, val heightDp: Int)

/**
 * The size the centre panel should have: as large as a wing until a stream runs ([streaming]), then the size for the
 * video of [resolution]. While [watching], the panel lies over the video and has that video's size whatever the
 * stream does.
 */
internal fun centreSize(resolution: StreamResolution, watching: Boolean, streaming: Boolean): CentreSize {
    if (!watching && !streaming) return CentreSize(WING_WIDTH_DP, WING_HEIGHT_DP)
    val fullWidth = resolution.spatialPanelWidthDp(
        videoHeightDp = STREAM_HEIGHT_DP,
        chromeHorizontalDp = 0,
        minWidthDp = STREAM_MIN_WIDTH_DP,
        maxWidthDp = STREAM_MAX_WIDTH_DP,
    )
    val height = if (watching) fullWidth * VIDEO_HEIGHT_PARTS / VIDEO_WIDTH_PARTS else STREAM_HEIGHT_DP
    return CentreSize(fullWidth, height)
}

/** The wings do not come nearer than this for a narrow centre: the media slot stays as wide. */
internal fun widthBetweenWingsDp(centreWidthDp: Int): Int = maxOf(centreWidthDp, WING_WIDTH_DP)

/** The panel is large while a stream runs. It stays large while one comes back, or it would jump twice for a drop. */
internal fun needsStreamSize(state: StreamConnectionState): Boolean =
    isInAppStreaming(state) || (state.status == StreamConnectionStatus.Reconnecting && state.activeTransport.inApp)

/** The URXR centre column stays large through a reconnect, so it does not jump twice for a drop. */
internal fun urxrStreamColumnWeight(streamSized: Boolean): Float =
    if (streamSized) STREAM_COLUMN_WEIGHT else IDLE_COLUMN_WEIGHT

private const val STREAM_COLUMN_WEIGHT = 1.8f
private const val IDLE_COLUMN_WEIGHT = 1.1f
