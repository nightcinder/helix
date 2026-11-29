package com.onyxlens.helix.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Cockpit Dark Theme Palette
val CyanPrimary = Color(0xFF00E5FF)
val CyanPrimaryContainer = Color(0xFF004D56)
val OnCyanPrimary = Color(0xFF001F24)
val OnCyanPrimaryContainer = Color(0xFF80F2FF)

val EmeraldAccent = Color(0xFF00E676)
val EmeraldContainer = Color(0xFF004D27)
val AmberAccent = Color(0xFFFFB300)
val AmberContainer = Color(0xFF5A3E00)
val RoseError = Color(0xFFFF5252)
val RoseErrorContainer = Color(0xFF5A0000)

val CockpitBackground = Color(0xFF0A0F14)
/** Deepest inset: terminal and code wells. Replaces the 05080C / 030507 / 070B0E literals. Not for chrome: on optical see-through it reads as a hole. */
val CockpitInset = Color(0xFF030507)
val CockpitSurface = Color(0xFF101720)
val CockpitSurfaceVariant = Color(0xFF182230)
val CockpitSurfaceBright = Color(0xFF223042)
val CockpitOnBackground = Color(0xFFE2E8F0)
val CockpitOnSurface = Color(0xFFE2E8F0)
val CockpitOnSurfaceVariant = Color(0xFF94A3B8)
/** Borders that identify a control (text fields, unselected chips): 3.3:1 on [CockpitSurface]. */
val CockpitOutlineStrong = Color(0xFF5B6B80)
/** Dividers only: about 1.75:1 on [CockpitSurface], so never the sole cue that something is a control. */
val CockpitOutlineSubtle = Color(0xFF334155)

internal val CockpitDarkColorScheme: ColorScheme = darkColorScheme(
    primary = CyanPrimary,
    onPrimary = OnCyanPrimary,
    primaryContainer = CyanPrimaryContainer,
    onPrimaryContainer = OnCyanPrimaryContainer,
    secondary = EmeraldAccent,
    onSecondary = Color(0xFF00391A),
    secondaryContainer = EmeraldContainer,
    onSecondaryContainer = Color(0xFF69F0AE),
    tertiary = AmberAccent,
    onTertiary = Color(0xFF3E2800),
    tertiaryContainer = AmberContainer,
    onTertiaryContainer = Color(0xFFFFD54F),
    background = CockpitBackground,
    onBackground = CockpitOnBackground,
    surface = CockpitSurface,
    onSurface = CockpitOnSurface,
    surfaceVariant = CockpitSurfaceVariant,
    onSurfaceVariant = CockpitOnSurfaceVariant,
    surfaceBright = CockpitSurfaceBright,
    surfaceContainerHigh = CockpitSurfaceVariant,
    error = RoseError,
    onError = Color(0xFF410002),
    errorContainer = RoseErrorContainer,
    onErrorContainer = Color(0xFFFFDAD6),
    outline = CockpitOutlineStrong,
    outlineVariant = CockpitOutlineSubtle,
)

/** Corner scale: 8 / 12 / 16 / 24, plus the 28 dock shell (24 item radius + 4 padding, concentric). */
val CornerSmall = 8.dp
val CornerMedium = 12.dp
val CornerLarge = 16.dp
val CornerXLarge = 24.dp
val CornerDockShell = 28.dp

/** Full pill: chips, the status chip and thin progress bars. */
val ShapeFull = RoundedCornerShape(percent = 50)

/** The 3dp tab indicator: fully rounded on its top edge only. */
val ShapeTabIndicator = RoundedCornerShape(topStartPercent = 100, topEndPercent = 100)

private val HelixShapes = Shapes(
    extraSmall = RoundedCornerShape(CornerSmall),
    small = RoundedCornerShape(CornerSmall),
    medium = RoundedCornerShape(CornerMedium),
    large = RoundedCornerShape(CornerLarge),
    extraLarge = RoundedCornerShape(CornerDockShell),
)

/** Type scale: the stock Material 3 defaults, which carry the platform line-height trimming the screens already render with. */
private val HelixTypography = Typography()

@Composable
fun HelixTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    // Project Helix is a dark-first homelab cockpit interface
    val reducedMotion = rememberObservedReducedMotion()
    CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
        MaterialTheme(
            colorScheme = CockpitDarkColorScheme,
            typography = HelixTypography,
            shapes = HelixShapes,
            content = content
        )
    }
}
