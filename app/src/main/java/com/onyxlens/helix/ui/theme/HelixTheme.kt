package com.onyxlens.helix.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Surfaces, darkest first. One step apart is subtle on purpose: the inner edge (HelixSurface.kt) separates them.
/** Panels, the dock and the terminal ground. */
val HelixPanel = Color(0xFF080C09)
/** Phone navigation, page headers and tab tracks. */
val HelixHeader = Color(0xFF0E140F)
/** Cards, rows and tiles. */
val HelixTile = Color(0xFF151F17)

/**
 * The tile color, one step off in blue. Material looks up text color by surface value and finds surfaceVariant first,
 * so an exact match would turn all text on tiles into secondary text.
 */
internal val HelixTileVariant = Color(0xFF151F18)

/** A control that sits on a panel or a tile. */
val HelixControl = Color(0xFF253628)
/** The one selected fill: rail item, tab, chip, toggle. */
val HelixSelected = Color(0xFF24452E)

/** Pale green means "act here": the primary fill, focus and the cursor. Never decoration. */
val HelixAction = Color(0xFFBFD6B5)
val HelixOnAction = Color(0xFF0D1D0F)

val HelixText = Color(0xFFEFF2EC)
/** Secondary text on [HelixSelected] and quiet actions, where [HelixTextSecondary] is too faint. */
val HelixTextStrong = Color(0xFFD1D8CE)
val HelixTextSecondary = Color(0xFFA2ADA1)

/**
 * Up, running, connected: the forest hue of [HelixSelected], light enough to see on a panel, a tile and the selected
 * fill itself.
 */
val HelixHealthy = Color(0xFF569F6C)
val HelixWarning = Color(0xFFE2BF7E)
val HelixWarningContainer = Color(0xFF33291A)
val HelixError = Color(0xFFE79B8B)
val HelixErrorContainer = Color(0xFF45241D)
private val HelixOnErrorContainer = Color(0xFFF7D9D2)
private val HelixOnAttention = Color(0xFF1C1206)

/** Borders that identify a control, such as a text field: above 3:1 on [HelixTile]. */
val HelixOutline = Color(0xFF6B786B)
/** Dividers only, never the sole cue that something is a control. */
val HelixDivider = Color(0xFF1F2721)

/**
 * Every Material role is set. A role left out falls back to Material's purple-grey baseline, which is how a stock
 * navigation bar or menu ends up in another palette.
 */
internal val HelixColorScheme: ColorScheme = darkColorScheme(
    primary = HelixAction,
    onPrimary = HelixOnAction,
    primaryContainer = HelixSelected,
    onPrimaryContainer = HelixText,
    inversePrimary = HelixSelected,
    secondary = HelixTextStrong,
    onSecondary = HelixOnAction,
    secondaryContainer = HelixSelected,
    onSecondaryContainer = HelixText,
    tertiary = HelixWarning,
    onTertiary = HelixOnAttention,
    tertiaryContainer = HelixWarningContainer,
    onTertiaryContainer = HelixWarning,
    background = HelixPanel,
    onBackground = HelixText,
    surface = HelixPanel,
    onSurface = HelixText,
    surfaceVariant = HelixTileVariant,
    onSurfaceVariant = HelixTextSecondary,
    surfaceTint = HelixPanel,
    inverseSurface = HelixText,
    inverseOnSurface = HelixPanel,
    error = HelixError,
    onError = HelixOnAttention,
    errorContainer = HelixErrorContainer,
    onErrorContainer = HelixOnErrorContainer,
    outline = HelixOutline,
    outlineVariant = HelixDivider,
    scrim = Color.Black,
    surfaceBright = HelixControl,
    surfaceDim = HelixPanel,
    surfaceContainerLowest = HelixPanel,
    surfaceContainerLow = HelixHeader,
    surfaceContainer = HelixTile,
    surfaceContainerHigh = HelixTile,
    surfaceContainerHighest = HelixControl,
    primaryFixed = HelixAction,
    primaryFixedDim = HelixAction,
    onPrimaryFixed = HelixOnAction,
    onPrimaryFixedVariant = HelixOnAction,
    secondaryFixed = HelixTextStrong,
    secondaryFixedDim = HelixTextStrong,
    onSecondaryFixed = HelixOnAction,
    onSecondaryFixedVariant = HelixOnAction,
    tertiaryFixed = HelixWarning,
    tertiaryFixedDim = HelixWarning,
    onTertiaryFixed = HelixOnAttention,
    onTertiaryFixedVariant = HelixOnAttention,
)

/** Corner scale: 8 / 12 / 16 / 24. The dock shell is the 24 step: 16 item radius + 8 padding, concentric. */
val CornerSmall = 8.dp
val CornerMedium = 12.dp
val CornerLarge = 16.dp
val CornerXLarge = 24.dp
val DockShellPadding = 8.dp

/** Full pill: count badges and thin progress bars. */
val ShapeFull = RoundedCornerShape(percent = 50)

private val HelixShapes = Shapes(
    extraSmall = RoundedCornerShape(CornerSmall),
    small = RoundedCornerShape(CornerMedium),
    medium = RoundedCornerShape(CornerLarge),
    large = RoundedCornerShape(CornerLarge),
    extraLarge = RoundedCornerShape(CornerXLarge),
)

/**
 * Hover 10% and press 18% of the control's own text colour. The glasses have no eye tracking, so hover is ours to draw.
 */
internal val HelixStateLayer = RippleAlpha(
    draggedAlpha = 0.18f,
    focusedAlpha = 0.14f,
    hoveredAlpha = 0.10f,
    pressedAlpha = 0.18f,
)

/** Dark only: Helix has no light theme. */
@OptIn(ExperimentalMaterial3Api::class)
// FunctionNaming: Compose UI conventions. DEPRECATION: Material has no other way to set hover and press opacity.
@Suppress("FunctionNaming", "DEPRECATION")
@Composable
fun HelixTheme(content: @Composable () -> Unit) {
    val reducedMotion = rememberObservedReducedMotion()
    MaterialTheme(
        colorScheme = HelixColorScheme,
        typography = HelixTypography,
        shapes = HelixShapes,
    ) {
        CompositionLocalProvider(
            // Material only sets this inside a Surface; its default is black, which is invisible here.
            LocalContentColor provides HelixText,
            LocalReducedMotion provides reducedMotion,
            LocalRippleConfiguration provides RippleConfiguration(rippleAlpha = HelixStateLayer),
            content = content,
        )
    }
}
