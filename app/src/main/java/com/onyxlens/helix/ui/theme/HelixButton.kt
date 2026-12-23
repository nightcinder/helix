package com.onyxlens.helix.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * One hierarchy for actions. Primary is the single pale green fill in a region, Secondary a tonal fill, Tertiary
 * plain text,
 * Destructive text in the error colour (always behind a confirm dialog), DestructiveConfirm the confirm button inside
 * that dialog.
 */
enum class HelixButtonVariant { Primary, Secondary, Tertiary, Destructive, DestructiveConfirm }

/** Large is the XR primary height (56dp); Medium (48dp) is the phone primary height and the minimum touch target. */
enum class HelixButtonSize(val height: Dp) { Large(56.dp), Medium(48.dp) }

data class HelixButtonColors(
    val container: Color,
    val content: Color,
    val disabledContainer: Color,
    val disabledContent: Color,
)

/** Variant to colour roles. Pure, so the mapping is unit tested without a composition. */
fun helixButtonColors(variant: HelixButtonVariant, scheme: ColorScheme): HelixButtonColors {
    val disabledContent = scheme.onSurface.copy(alpha = 0.38f)
    val disabledFill = scheme.onSurface.copy(alpha = 0.12f)
    return when (variant) {
        HelixButtonVariant.Primary -> HelixButtonColors(scheme.primary, scheme.onPrimary, disabledFill, disabledContent)
        HelixButtonVariant.Secondary ->
            HelixButtonColors(scheme.surfaceContainerHighest, scheme.onSurface, disabledFill, disabledContent)
        HelixButtonVariant.Tertiary -> HelixButtonColors(
            Color.Transparent,
            scheme.secondary,
            Color.Transparent,
            disabledContent,
        )
        HelixButtonVariant.Destructive -> HelixButtonColors(Color.Transparent, scheme.error, Color.Transparent, disabledContent)
        HelixButtonVariant.DestructiveConfirm ->
            HelixButtonColors(scheme.errorContainer, scheme.onErrorContainer, disabledFill, disabledContent)
    }
}

/** Filled buttons carry an edge of light: along the top of the primary fill, all round the quieter ones. */
private val PrimaryHighlight = BorderStroke(
    1.dp,
    Brush.verticalGradient(0f to Color.White.copy(alpha = 0.4f), 0.5f to Color.Transparent),
)

private fun HelixButtonVariant.edge(): BorderStroke? = when (this) {
    HelixButtonVariant.Primary -> PrimaryHighlight
    HelixButtonVariant.Secondary, HelixButtonVariant.DestructiveConfirm -> HelixEdge.Control
    HelixButtonVariant.Tertiary, HelixButtonVariant.Destructive -> null
}

/** Primary actions are 56dp on XR and 48dp on a phone; everything else is the 48dp minimum. */
fun HelixButtonVariant.defaultSize(formFactor: HelixFormFactor = HelixFormFactor.Xr): HelixButtonSize =
    if (this == HelixButtonVariant.Primary && formFactor == HelixFormFactor.Xr) HelixButtonSize.Large else HelixButtonSize.Medium

/** A pending button ignores clicks until the action resolves, exactly like a disabled one. */
fun helixButtonInteractive(enabled: Boolean, pending: Boolean): Boolean = enabled && !pending

/**
 * [pending] swaps the icon for a spinner, keeps the label, locks the width the button had before it went pending,
 * and disables the button until the action resolves. Press scale comes from [pressScale] (Motion.kt).
 */
@Composable
fun HelixButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: HelixButtonVariant = HelixButtonVariant.Primary,
    size: HelixButtonSize = variant.defaultSize(LocalHelixFormFactor.current),
    icon: ImageVector? = null,
    enabled: Boolean = true,
    pending: Boolean = false,
) {
    val colors = helixButtonColors(variant, MaterialTheme.colorScheme)
    val interaction = remember { MutableInteractionSource() }
    var idleWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    Button(
        onClick = onClick,
        enabled = helixButtonInteractive(enabled, pending),
        interactionSource = interaction,
        shape = RoundedCornerShape(CornerLarge),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.container,
            contentColor = colors.content,
            // Pending keeps the live colours: it is "working", not "unavailable".
            disabledContainerColor = if (pending) colors.container else colors.disabledContainer,
            disabledContentColor = if (pending) colors.content else colors.disabledContent,
        ),
        elevation = null,
        border = if (enabled) variant.edge() else null,
        contentPadding = PaddingValues(horizontal = 24.dp),
        modifier = modifier
            .pressScale(interaction)
            .heightIn(min = size.height)
            .then(if (pending && idleWidthPx > 0) Modifier.widthIn(min = with(density) { idleWidthPx.toDp() }) else Modifier)
            .onSizeChanged { if (!pending) idleWidthPx = it.width }
            .semantics { if (pending) stateDescription = "Working" },
    ) {
        if (pending) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
            Spacer(modifier = Modifier.width(8.dp))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
