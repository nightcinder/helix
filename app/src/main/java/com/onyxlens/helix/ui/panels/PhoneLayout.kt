package com.onyxlens.helix.ui.panels

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.onyxlens.helix.ui.cockpit.DockActionButton
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.stream.StreamControls
import com.onyxlens.helix.ui.theme.CornerDockShell
import com.onyxlens.helix.ui.theme.ShapeFull
import com.onyxlens.helix.ui.theme.pressScale

/** Below this width a phone header cannot hold the status chip and the streaming controls in one row. */
internal const val TIGHT_HEADER_WIDTH_DP = 480

/** Below this width the dedicated phone streaming controls row switches to icon-only items so labels never clip. */
internal const val TIGHT_CONTROLS_COMPACT_BELOW_DP = 400

/** Dock labels are hidden below this width; while streaming (HUD joins the row) below [DOCK_STREAMING_COMPACT_BELOW_DP]. */
internal const val DOCK_COMPACT_BELOW_DP = 640
internal const val DOCK_STREAMING_COMPACT_BELOW_DP = 1500

/** DESIGN.md scrim over live video (#000000 @ 72%). */
private val ImmersiveHandleScrim = Color.Black.copy(alpha = 0.72f)

enum class StreamControlsPlacement {
    /** Keys, Clipboard and Disconnect sit in the header row. */
    INLINE,

    /** A tight phone header would squeeze the status chip to nothing, so the controls get their own row below it. */
    OWN_ROW,
}

/** Icon-only dock items on narrow screens, and while the streaming HUD joins the row. */
internal fun dockCompact(widthDp: Int, streaming: Boolean): Boolean =
    widthDp < DOCK_COMPACT_BELOW_DP || (streaming && widthDp < DOCK_STREAMING_COMPACT_BELOW_DP)

internal fun streamControlsPlacement(widthDp: Int, streaming: Boolean, phone: Boolean): StreamControlsPlacement =
    if (phone && streaming && widthDp < TIGHT_HEADER_WIDTH_DP) StreamControlsPlacement.OWN_ROW else StreamControlsPlacement.INLINE

internal fun phoneControlsCompact(widthDp: Int): Boolean = widthDp < TIGHT_CONTROLS_COMPACT_BELOW_DP

internal fun isLandscape(widthDp: Int, heightDp: Int): Boolean = widthDp > heightDp

/** A 2D device held in landscape on the Stream area while a stream runs enters full-bleed immersive mode. */
internal fun landscapeImmersive(
    phone: Boolean,
    widthDp: Int,
    heightDp: Int,
    streaming: Boolean,
    area: CockpitArea = CockpitArea.STREAM,
): Boolean = phone && streaming && area == CockpitArea.STREAM && isLandscape(widthDp, heightDp)

/** Hides the status and navigation bars while [enabled]; a swipe from the edge shows them briefly. */
@Composable
internal fun ImmersiveSystemBars(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        val window = view.context.findActivity()?.window
        if (window == null || !enabled) {
            onDispose { }
        } else {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** The streaming controls on their own dock-style row, for a tight phone header. */
@Composable
internal fun PhoneStreamControlsRow(
    viewModel: StreamViewModel,
    uiState: StreamUiState,
    compact: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(CornerDockShell),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StreamControls(viewModel = viewModel, uiState = uiState, compact = compact)
        }
    }
}

/** Top-centre scrim pill shown while the landscape immersive header is collapsed (keeps all four corners clear). */
@Composable
internal fun ImmersiveRevealPill(onShowChrome: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .padding(top = 4.dp)
            .pressScale(interaction)
            .defaultMinSize(minWidth = DockTouchTarget, minHeight = DockTouchTarget)
            .clip(ShapeFull)
            .background(ImmersiveHandleScrim)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onShowChrome)
            .semantics { contentDescription = "Show controls" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Collapses the header back into landscape immersive mode once the user has finished using the controls. */
@Composable
internal fun ImmersiveCollapseButton(onHideChrome: () -> Unit, compact: Boolean) {
    DockActionButton(
        icon = Icons.Default.ExpandLess,
        label = "Hide",
        onClick = onHideChrome,
        compact = compact,
        description = "Hide controls",
    )
}
