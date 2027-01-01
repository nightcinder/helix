package com.onyxlens.helix.ui.cockpit

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.ui.parts.HelixMenu
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.stream.pcInUse
import com.onyxlens.helix.ui.stream.settingsInUse
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.CornerXLarge
import com.onyxlens.helix.ui.theme.DockShellPadding
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixHealthy
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixItemColors
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixWarning
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors
import com.onyxlens.helix.ui.theme.pressScale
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

/** Dock items are 16 and sit in a 24 shell with 8 of padding, so the corners are concentric. Panels are 24. */
val DockCorner = CornerLarge
val PanelCorner = CornerXLarge

/** Between the icon of a dock item and its label. */
private val LabelGap = 6.dp

/** Minimum touch target for every dock control. */
val DockTouchTarget = 48.dp

/** What the dock shows for the stream chip; null hides the chip. [fields] are the popover rows (real values only). */
@Immutable
data class DockStreamChip(
    val label: String,
    val tone: ChipTone,
    val icon: StatusIcon,
    val fields: List<ChipField>,
    /** The longest [label] of this kind. A changing label then hides or shows no other. */
    val widestLabel: String = label,
    /** The label has numbers that change all the time, so the chip is always as wide as [widestLabel]. */
    val hasNumbers: Boolean = false,
)

/**
 * The ONE header / pill dock used by Android XR (Orbiter), Home Space, phone/tablet and the URXR external display.
 * Items whose callback is null are not shown, so a host can leave out what its layout already provides.
 * Order, left to right: [leading] (area tabs), status chip, Terminal / Workspace / House / Media toggles, Alerts,
 * [streamControls] (only while streaming), Home/Full Space switch, [overflow] menu.
 *
 * The dock shows what fits in the room it gets ([DockRow]). Labels give way first, then the display in [leading], then
 * the text of the chip; if the icons alone are too wide, it takes a second row. Nothing is ever out of view.
 *
 * Terminal / Workspace / House / Media are toggles whose filled state shows visibility. Alerts appears only here.
 * The chip is the only connection status; its popover holds the details.
 */
@Composable
fun CockpitDock(
    modifier: Modifier = Modifier,
    terminalSelected: Boolean = false,
    onToggleTerminal: (() -> Unit)? = null,
    workspaceSelected: Boolean = false,
    onToggleWorkspace: (() -> Unit)? = null,
    houseSelected: Boolean = false,
    onToggleHouse: (() -> Unit)? = null,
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
    /** Non-null shows the Recenter action beside the space switch. */
    onRecenter: (() -> Unit)? = null,
    /** Header mode (Home Space, phone): the row spans the width and [leading] / the rest sit at opposite ends. */
    fillWidth: Boolean = false,
    /** Area tabs in Home Space: items with a [DockRank] that leads. */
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
        shape = RoundedCornerShape(CornerXLarge),
        color = HelixPanel,
        border = HelixEdge.Panel,
        modifier = modifier,
    ) {
        DockRow(modifier = Modifier.padding(DockShellPadding), spread = dockSpread(fillWidth, chipAtStart)) {
            leading?.invoke()
            if (streamChipContent != null || streamChip != null) {
                Box(modifier = Modifier.dockFlexible()) {
                    streamChipContent?.invoke() ?: streamChip?.let { StreamStatusChip(it) }
                }
            }
            onToggleTerminal?.let { DockToggle(HelixIcons.Terminal, "Terminal", terminalSelected, it) }
            onToggleWorkspace?.let { DockToggle(HelixIcons.Stack, "Workspace", workspaceSelected, it) }
            onToggleHouse?.let { DockToggle(HelixIcons.House, "House", houseSelected, it) }
            onToggleMedia?.let { DockToggle(HelixIcons.Media, "Media", mediaSelected, it) }
            onOpenAlerts?.let { DockAlertsButton(alertCount, hasCriticalAlerts, alertsSelected, it) }
            streamControls?.let { controls -> Box(modifier = Modifier.dockRank(DockRank.STREAM)) { controls() } }
            onToggleSpace?.let { DockSpaceButton(inFullSpace = inFullSpace, onClick = it) }
            onRecenter?.let { DockRecenterButton(onClick = it) }
            overflow?.invoke()
        }
    }
}

private fun dockSpread(fillWidth: Boolean, chipAtStart: Boolean): DockSpread = when {
    !fillWidth -> DockSpread.NONE
    chipAtStart -> DockSpread.AFTER_CHIP
    else -> DockSpread.BEFORE_CHIP
}

/** Press-scaled, clipped, 48dp-minimum clickable surface shared by every dock item. */
@Composable
private fun Modifier.dockItem(
    onClick: () -> Unit,
    role: Role,
    colors: HelixItemColors = helixItemColors(selected = false),
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return this
        .pressScale(interaction)
        .defaultMinSize(minWidth = DockTouchTarget, minHeight = DockTouchTarget)
        .helixItem(colors, RoundedCornerShape(DockCorner))
        .clickable(interactionSource = interaction, indication = LocalIndication.current, role = role, onClick = onClick)
}

@Composable
private fun DockToggle(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = helixItemColors(selected)
    val content = colors.content
    DockRow(
        modifier = Modifier
            .dockItem(onClick, Role.Switch, colors)
            .semantics {
                this.selected = selected
                contentDescription = if (selected) "$label, shown" else "$label, hidden"
            }
            .padding(horizontal = 14.dp),
        gap = LabelGap,
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
        DockLabel(label, content)
    }
}

/** The name of a dock item, when the dock has room for it. The item's description has the name in any case. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun DockLabel(text: String, color: Color) {
    DockWhole { Text(text, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

/**
 * A plain dock action (Keys, Clipboard, Disconnect, Home Space): an icon, and a label when there is room for it. With
 * [compact] it is an icon whatever the room. The label stays as the accessibility description either way.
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
    val colors = helixItemColors(selected = false, idleContainer = containerColor)
    val tint = colors.content
    DockRow(
        modifier = modifier
            .dockItem(onClick, role, colors)
            .semantics { contentDescription = description }
            .padding(horizontal = 14.dp),
        gap = LabelGap,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        if (!compact) DockLabel(label, tint)
    }
}

/** Labeled Full Space / Home Space switch: the label names the space you will move to. Same 48dp height as the toggles. */
@Composable
private fun DockSpaceButton(inFullSpace: Boolean, onClick: () -> Unit) {
    val label = if (inFullSpace) "Home Space" else "Full Space"
    DockActionButton(
        icon = if (inFullSpace) HelixIcons.HomeSpace else HelixIcons.FullSpace,
        label = label,
        onClick = onClick,
        compact = false,
        description = "Switch to $label",
    )
}

/** Labeled Recenter action shown beside the space switch in XR, matching Tree. */
@Composable
private fun DockRecenterButton(onClick: () -> Unit) {
    DockActionButton(
        icon = HelixIcons.AllLights,
        label = "Recenter",
        onClick = onClick,
        compact = false,
    )
}

@Composable
private fun DockAlertsButton(
    count: Int,
    critical: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tone = when {
        critical -> HelixError
        count > 0 -> HelixWarning
        else -> MaterialTheme.colorScheme.onSurface
    }
    DockRow(
        modifier = Modifier
            .dockItem(onClick, Role.Button, helixItemColors(selected))
            .semantics { contentDescription = if (count > 0) "Alerts, $count active" else "Alerts" }
            .padding(horizontal = 14.dp),
        gap = LabelGap,
    ) {
        Icon(HelixIcons.Bell, contentDescription = null, tint = tone, modifier = Modifier.size(20.dp))
        DockLabel("Alerts", tone)
        AlertCountBadge(count = count, hasCritical = critical, modifier = Modifier.dockFixed())
    }
}

@Composable
fun toneColor(tone: ChipTone): Color = when (tone) {
    ChipTone.GOOD -> HelixHealthy
    ChipTone.WARN -> HelixWarning
    ChipTone.BAD -> HelixError
    ChipTone.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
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
        DockRow(
            modifier = Modifier
                .pressScale(interaction)
                .defaultMinSize(minWidth = DockTouchTarget, minHeight = DockTouchTarget)
                .clip(RoundedCornerShape(DockCorner))
                .clickable(interactionSource = interaction, indication = LocalIndication.current, role = Role.Button) { open = !open }
                .semantics {
                    contentDescription = "Stream status, ${chip.label}. Tap for details"
                    stateDescription = if (open) "Details shown" else "Details hidden"
                }
                .padding(horizontal = 16.dp),
            gap = 8.dp,
        ) {
            StatusIconView(chip.icon, color)
            val style = MaterialTheme.typography.labelLarge
            DockChipText(
                widest = chip.widestLabel,
                style = style,
                hold = chip.hasNumbers,
                modifier = Modifier.dockFlexible(),
            ) {
                Text(
                    text = chip.label,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = style,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HelixMenu(expanded = open, onDismiss = { open = false }) {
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
        StatusIcon.TRIANGLE -> Icon(
            HelixIcons.Warning,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(14.dp),
        )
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
    val pc = ui.pcInUse()
    return DockStreamChip(
        label = streamChipLabel(pc, ui.telemetry.rttMs, status, ui.telemetry.fps),
        tone = streamChipTone(status),
        icon = statusIconFor(status),
        fields = chipPopoverFields(
            host = pc,
            // The app only means something once a host is picked.
            app = ui.streamState.settingsInUse(ui.config).appTitle.takeIf { pc != null },
            network = network,
            status = status,
            transport = ui.streamState.activeTransport,
            codec = ui.telemetry.activeCodec,
            telemetry = ui.telemetry,
        ),
        widestLabel = widestChipLabel(pc, status),
        hasNumbers = status == StreamConnectionStatus.Connected,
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
