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

/** The session panel stands in front of the centre panel and stays clear of the wings beside it. */
internal const val SESSION_WIDTH_DP = 700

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

/** The wings do not come nearer than this for a narrow centre: the media slot and the session panel stay as wide. */
internal fun widthBetweenWingsDp(centreWidthDp: Int): Int = maxOf(centreWidthDp, WING_WIDTH_DP)

/**
 * The panel is large while a stream runs. Nothing sets Reconnecting for a stream yet; when something does, the panel
 * must stay large, because the picture is still in it.
 */
internal fun needsStreamSize(state: StreamConnectionState): Boolean =
    isInAppStreaming(state) || (state.status == StreamConnectionStatus.Reconnecting && state.activeTransport.inApp)
