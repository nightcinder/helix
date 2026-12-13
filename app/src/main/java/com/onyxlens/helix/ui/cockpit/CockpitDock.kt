package com.onyxlens.helix.ui.cockpit

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CropLandscape
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.ui.monitoring.AlertCountBadge
import com.onyxlens.helix.ui.theme.AmberAccent
import com.onyxlens.helix.ui.theme.CornerDockShell
import com.onyxlens.helix.ui.theme.CornerXLarge
import com.onyxlens.helix.ui.theme.CyanPrimary
import com.onyxlens.helix.ui.theme.EmeraldAccent
import com.onyxlens.helix.ui.theme.OnCyanPrimary
import com.onyxlens.helix.ui.theme.RoseError
import com.onyxlens.helix.ui.theme.pressScale
import com.onyxlens.helix.ui.theme.ShapeFull

/** Shared corner radii: dock items and panels use the 24dp step of the theme scale; the dock shell is [CornerDockShell] (28 = 24 + 4 padding). */
val DockCorner = CornerXLarge
val PanelCorner = CornerXLarge

/** Minimum touch target for every dock control. */
val DockTouchTarget = 48.dp

/** What the dock shows for the stream chip; null hides the chip. [fields] are the popover rows (real values only). */
@Immutable
data class DockStreamChip(
    val label: String,
    val tone: ChipTone,
    val icon: StatusIcon,
    val fields: List<ChipField>,
)

/**
 * The ONE header / pill dock used by Android XR (Orbiter), Home Space, phone/tablet and the URXR external display.
 * Items whose callback is null are not shown, so a host can leave out what its layout already provides.
 * Order, left to right: [leading] (area tabs), status chip, Terminal / Workspace / Media toggles, Alerts,
 * [streamControls] (only while streaming), Home/Full Space switch, [overflow] menu.
 *
 * Terminal / Workspace / Media are toggles whose filled state shows visibility. Alerts appears only here.
 * The chip is the only connection status; its popover holds the details.
 */
@Composable
fun CockpitDock(
    modifier: Modifier = Modifier,
    terminalSelected: Boolean = false,
    onToggleTerminal: (() -> Unit)? = null,
    workspaceSelected: Boolean = false,
    onToggleWorkspace: (() -> Unit)? = null,
    mediaSelected: Boolean = false,
    onToggleMedia: (() -> Unit)? = null,
    alertCount: Int = 0,
    hasCriticalAlerts: Boolean = false,
    alertsSelected: Boolean = false,
    onOpenAlerts: (() -> Unit)? = null,
    streamChip: DockStreamChip? = null,
    streamChipContent: (@Composable () -> Unit)? = null,
    /** Non-null shows the Home Space toggle; [inFullSpace] chooses which icon is displayed. */
    onToggleSpace: (() -> Unit)? = null,
    inFullSpace: Boolean = true,
    /** Hide the text labels (phones, narrow strips). */
    compact: Boolean = false,
    /** Header mode (Home Space, phone): the row spans the width and [leading] / the rest sit at opposite ends. */
    fillWidth: Boolean = false,
    /** Area tabs in Home Space. */
    leading: (@Composable () -> Unit)? = null,
    /** Phone: the status chip sits at the start, before the right-aligned actions. */
    chipAtStart: Boolean = false,
    /** Streaming HUD (Keys, Clipboard, Disconnect); shown only while a stream runs. */
    streamControls: (@Composable () -> Unit)? = null,
    /** The overflow (three dots) menu button. */
    overflow: (@Composable () -> Unit)? = null,
) {
    TrackRecomposition("CockpitDock")
    Surface(
        shape = RoundedCornerShape(CornerDockShell),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .padding(4.dp)
                .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier.horizontalScroll(rememberScrollState())),
        ) {
            leading?.invoke()
            DockChipArea(
                streamChip = streamChip,
                streamChipContent = streamChipContent,
                chipAtStart = chipAtStart,
                fillWidth = fillWidth,
            )
            onToggleTerminal?.let { DockToggle(Icons.Default.Terminal, "Terminal", terminalSelected, it, compact) }
            onToggleWorkspace?.let { DockToggle(Icons.Default.Layers, "Workspace", workspaceSelected, it, compact) }
            onToggleMedia?.let { DockToggle(Icons.Default.PlayCircle, "Media", mediaSelected, it, compact) }
            onOpenAlerts?.let { DockAlertsButton(alertCount, hasCriticalAlerts, alertsSelected, it, compact) }
            streamControls?.invoke()
            onToggleSpace?.let { DockSpaceButton(inFullSpace = inFullSpace, onClick = it, compact = compact) }
            overflow?.invoke()
        }
    }
}

/** Press-scaled, clipped, 48dp-minimum clickable surface shared by every dock item. */
@Composable
private fun Modifier.dockItem(onClick: () -> Unit, role: Role, background: Color = Color.Transparent): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return this
        .pressScale(interaction)
        .defaultMinSize(minWidth = DockTouchTarget, minHeight = DockTouchTarget)
        .clip(RoundedCornerShape(DockCorner))
        .background(background)
        .clickable(interactionSource = interaction, indication = LocalIndication.current, role = role, onClick = onClick)
}

@Composable
private fun DockToggle(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    compact: Boolean,
) {
    val container = if (selected) CyanPrimary else Color.Transparent
    val content = if (selected) OnCyanPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .dockItem(onClick, Role.Switch, container)
            .semantics {
                this.selected = selected
                contentDescription = if (selected) "$label, shown" else "$label, hidden"
            }
            .padding(horizontal = if (compact) 12.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
        if (!compact) {
            Text(label, color = content, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/**
 * A plain dock action (Keys, Clipboard, Disconnect, Home Space): icon plus label, icon only when [compact]. The label
 * stays as the accessibility description either way.
 */
@Composable
fun DockActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent,
    description: String = label,
    role: Role = Role.Button,
) {
    val tint = MaterialTheme.colorScheme.onSurface
    Row(
        modifier = modifier
            .dockItem(onClick, role, containerColor)
            .semantics { contentDescription = description }
            .padding(horizontal = if (compact) 12.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        if (!compact) Text(label, color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Labeled Full Space / Home Space switch: the label names the space you will move to. Same 48dp height as the toggles. */
@Composable
private fun DockSpaceButton(inFullSpace: Boolean, onClick: () -> Unit, compact: Boolean) {
    val label = if (inFullSpace) "Home Space" else "Full Space"
    DockActionButton(
        icon = if (inFullSpace) Icons.Default.CropLandscape else Icons.Default.Fullscreen,
        label = label,
        onClick = onClick,
        compact = compact,
        description = "Switch to $label",
    )
}

@Composable
private fun DockAlertsButton(
    count: Int,
    critical: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    compact: Boolean,
) {
    val tone = when {
        critical -> RoseError
        count > 0 -> AmberAccent
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .dockItem(onClick, Role.Button, if (selected) tone.copy(alpha = 0.22f) else Color.Transparent)
            .semantics { contentDescription = if (count > 0) "Alerts, $count active" else "Alerts" }
            .padding(horizontal = if (compact) 12.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(Icons.Default.Notifications, contentDescription = null, tint = tone, modifier = Modifier.size(20.dp))
        if (!compact) Text("Alerts", color = tone, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        AlertCountBadge(count = count, hasCritical = critical)
    }
}

@Composable
fun toneColor(tone: ChipTone): Color = when (tone) {
    ChipTone.GOOD -> EmeraldAccent
    ChipTone.WARN -> AmberAccent
    ChipTone.BAD -> RoseError
    ChipTone.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun RowScope.DockChipArea(
    streamChip: DockStreamChip?,
    streamChipContent: (@Composable () -> Unit)?,
    chipAtStart: Boolean,
    fillWidth: Boolean,
) {
    val hasChip = streamChipContent != null || streamChip != null
    if (hasChip && chipAtStart) {
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            streamChipContent?.invoke() ?: streamChip?.let { StreamStatusChip(it) }
        }
    } else {
        if (fillWidth) Spacer(modifier = Modifier.weight(1f))
        streamChipContent?.invoke() ?: streamChip?.let { StreamStatusChip(it) }
    }
}

/**
 * Self-contained status chip that observes [streamUiStateFlow] locally so telemetry ticks
 * (FPS / RTT / bitrate) recompose only this chip and never the surrounding dock or panels.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun LiveStreamStatusChip(
    streamUiStateFlow: StateFlow<StreamUiState>,
    network: String? = null,
) {
    TrackRecomposition("LiveStreamStatusChip")
    val chip by streamUiStateFlow.collectSliceWithLifecycle(key = network) {
        dockStreamChip(it, network)
    }
    StreamStatusChip(chip)
}

/** "host - state" with a state icon; tap opens a popover with the details. This is the only connection status. */
@Composable
private fun StreamStatusChip(chip: DockStreamChip) {
    var open by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val color = toneColor(chip.tone)
    Box {
        Row(
            modifier = Modifier
                .pressScale(interaction)
                .defaultMinSize(minHeight = DockTouchTarget)
                .clip(ShapeFull)
                .background(MaterialTheme.colorScheme.surfaceBright)
                .clickable(interactionSource = interaction, indication = LocalIndication.current, role = Role.Button) { open = !open }
                .semantics {
                    contentDescription = "Stream status, ${chip.label}. Tap for details"
                    stateDescription = if (open) "Details shown" else "Details hidden"
                }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusIconView(chip.icon, color)
            Text(
                text = chip.label,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            chip.fields.forEach { field -> ChipFieldRow(field) }
        }
    }
}

/** 12dp state icon. Shape, not colour alone, carries the state: filled dot, spinner, hollow ring, triangle. */
@Composable
private fun StatusIconView(icon: StatusIcon, color: Color) {
    when (icon) {
        StatusIcon.FILLED_DOT -> Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(color))
        StatusIcon.HOLLOW -> Box(modifier = Modifier.size(12.dp).border(2.dp, color, CircleShape))
        StatusIcon.SPINNER -> CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp, color = color)
        StatusIcon.TRIANGLE -> Icon(Icons.Default.Warning, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun ChipFieldRow(field: ChipField) {
    Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Text(
            text = field.label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(80.dp),
        )
        Text(
            text = field.value,
            style = MaterialTheme.typography.bodyMedium.merge(TextStyle(fontFeatureSettings = "tnum")),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Builds the dock's stream chip from the stream view-model state. [network] is "LAN" / "WAN", or null while unknown. */
fun dockStreamChip(ui: com.onyxlens.helix.ui.state.StreamUiState, network: String? = null): DockStreamChip {
    val status = ui.streamState.status
    return DockStreamChip(
        label = streamChipLabel(ui.hostName, ui.telemetry.rttMs, status, ui.telemetry.fps),
        tone = streamChipTone(status),
        icon = statusIconFor(status),
        fields = chipPopoverFields(
            host = ui.hostName,
            // The app only means something once a host is picked.
            app = ui.config.appTitle.takeIf { ui.hostName != null },
            network = network,
            status = status,
            transport = ui.streamState.activeTransport,
            codec = ui.telemetry.activeCodec,
            telemetry = ui.telemetry,
        ),
    )
}

/** Small section label used across the redesigned panels (sentence case, no tracked caps). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
