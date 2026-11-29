package com.onyxlens.helix.ui.theme

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp

/**
 * Which DESIGN.md column applies: a phone / tablet in 2D, or an Android XR headset (pinch + gaze). It decides the
 * primary button height (48 phone / 56 XR) and the card radius (12 phone / 16 XR).
 */
enum class HelixFormFactor { Phone, Xr }

/** Provided by the signed-in cockpit; XR is the default so a stray composable keeps the larger targets. */
val LocalHelixFormFactor = compositionLocalOf { HelixFormFactor.Xr }

fun helixFormFactor(isAndroidXr: Boolean): HelixFormFactor = if (isAndroidXr) HelixFormFactor.Xr else HelixFormFactor.Phone

/** Cards: radius 16 on XR, 12 on a phone. */
fun HelixFormFactor.cardCorner(): Dp = if (this == HelixFormFactor.Phone) CornerMedium else CornerLarge
