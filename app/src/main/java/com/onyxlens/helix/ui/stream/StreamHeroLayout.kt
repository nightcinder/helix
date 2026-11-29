package com.onyxlens.helix.ui.stream

/** How the launch card sits relative to the video well while no stream runs. */
enum class StreamHeroLayout {
    /** The card floats over the video well (XR, tablets, phone in landscape where height is short). */
    CARD_OVER_VIDEO,

    /** Phone in portrait: the video well keeps its aspect ratio on top and the card sits below it. */
    VIDEO_ABOVE_CARD,
}

fun streamHeroLayout(phone: Boolean, landscape: Boolean): StreamHeroLayout =
    if (phone && !landscape) StreamHeroLayout.VIDEO_ABOVE_CARD else StreamHeroLayout.CARD_OVER_VIDEO
