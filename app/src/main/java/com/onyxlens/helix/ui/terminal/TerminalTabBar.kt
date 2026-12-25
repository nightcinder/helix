package com.onyxlens.helix.ui.terminal

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.parts.rememberKeepInSight
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixStatus
import com.onyxlens.helix.ui.theme.HelixStatusDot
import com.onyxlens.helix.ui.theme.HelixWarning
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors

/** How a terminal session looks on its tab. */
internal fun TerminalConnectionState.toHelixStatus(): HelixStatus = when (this) {
    TerminalConnectionState.Connected -> HelixStatus.Healthy
    TerminalConnectionState.Connecting, TerminalConnectionState.Reconnecting -> HelixStatus.Warning
    TerminalConnectionState.DataExpired, TerminalConnectionState.Error -> HelixStatus.Error
    TerminalConnectionState.Disconnected -> HelixStatus.Unknown
}

/** One tab per open session. [activeTabId] is null while something else than a session is in front. */
@Suppress("FunctionNaming", "LongParameterList") // Compose UI conventions.
@Composable
fun TerminalTabBar(
    tabs: List<TerminalTabState>,
    activeTabId: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    modifier: Modifier = Modifier,
    isAlternateScreen: Boolean = false,
) {
    val labels = remember(tabs) { terminalTabLabels(tabs) }
    val row = rememberKeepInSight()
    Row(
        modifier = modifier.horizontalScroll(row.scroll),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { tab ->
            val active = tab.id == activeTabId
            TerminalTab(
                label = labels.getValue(tab.id),
                state = tab.state,
                active = active,
                fullScreen = active && isAlternateScreen,
                onSelect = { onSelectTab(tab.id) },
                onClose = { onCloseTab(tab.id) },
                modifier = if (active) row.child else Modifier,
            )
        }
    }
}

@Suppress("FunctionNaming", "LongParameterList") // Compose UI conventions.
@Composable
private fun TerminalTab(
    label: String,
    state: TerminalConnectionState,
    active: Boolean,
    fullScreen: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val colors = helixItemColors(active)
    Row(
        modifier = modifier
            .helixItem(colors, RoundedCornerShape(CornerLarge))
            .selectable(selected = active, role = Role.Tab, onClick = onSelect)
            .defaultMinSize(minWidth = DockTouchTarget, minHeight = DockTouchTarget)
            .padding(start = 16.dp, end = if (active) 0.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // A tab that works needs no mark. One in the background that does not shows it here.
        if (state != TerminalConnectionState.Connected) HelixStatusDot(state.toHelixStatus())
        Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.content, maxLines = 1)
        if (fullScreen) {
            Text(
                "[ALT]",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = HelixWarning,
            )
        }
        if (active) {
            IconButton(onClick = onClose, modifier = Modifier.size(DockTouchTarget)) {
                Icon(
                    HelixIcons.Close,
                    contentDescription = "Close $label",
                    modifier = Modifier.size(16.dp),
                    tint = colors.content,
                )
            }
        }
    }
}
