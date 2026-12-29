package com.onyxlens.helix.ui.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.DetachedPanelActivity
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.parts.HelixMenu
import com.onyxlens.helix.ui.parts.HelixMenuItem
import com.onyxlens.helix.ui.stream.LaunchHost
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.CornerXLarge
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixDivider
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.HelixWarning
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors

private val BarHeight = 64.dp
private val BarPadding = 8.dp
private val BarActionHeight = 48.dp
private val PickerIcon = 16.dp
private val BarIcon = 20.dp
private const val FULL_SPACE_TABS_LABEL = "Hide tabs"
private const val FULL_SPACE_TABS_SHOW_LABEL = "Show tabs"

/**
 * One top bar for the whole Tree screen: PC picker on the left, alerts count and the overflow menu on the right.
 * It is drawn above the panes in Home Space and at the top of whichever Full Space panel is showing.
 */
@Suppress("FunctionNaming", "LongParameterList", "LongMethod") // Compose UI conventions.
@Composable
internal fun TreeTopBar(
    hostName: String?,
    hostState: String?,
    hostOptions: List<LaunchHost>,
    hostSummary: (LaunchHost) -> String,
    hostsLoading: Boolean,
    hostsFailed: Boolean,
    selectedHost: TermixHost?,
    onPickHost: (TermixHost) -> Unit,
    onRefreshHosts: () -> Unit,
    alertCount: Int,
    onAlerts: () -> Unit,
    inFullSpace: Boolean,
    isXr: Boolean,
    treeVisible: Boolean,
    tabsVisible: Boolean,
    canDetach: Boolean,
    canUseTrackpad: Boolean,
    onRefresh: () -> Unit,
    onSnippets: () -> Unit,
    onSwitchSpace: () -> Unit,
    onRecenter: () -> Unit,
    onTrackpad: () -> Unit,
    onToggleTree: () -> Unit,
    onToggleTabs: () -> Unit,
    onDetach: (String) -> Unit,
    onSettings: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pickerOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val closeMenu = {
        menuOpen = false
        confirmSignOut = false
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(BarHeight)
            .helixItem(helixItemColors(selected = false, idleContainer = HelixTile), RoundedCornerShape(CornerXLarge))
            .padding(BarPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HostPicker(
            hostName = hostName,
            hostState = hostState,
            hostOptions = hostOptions,
            hostSummary = hostSummary,
            hostsLoading = hostsLoading,
            hostsFailed = hostsFailed,
            selectedHost = selectedHost,
            open = pickerOpen,
            onOpenChange = { pickerOpen = it },
            onPick = onPickHost,
            onRefresh = onRefreshHosts,
            modifier = Modifier.weight(1f),
        )
        AlertsButton(alertCount = alertCount, onClick = onAlerts)
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(BarActionHeight)) {
                Icon(
                    HelixIcons.More,
                    contentDescription = "Menu",
                    tint = HelixText,
                    modifier = Modifier.size(BarIcon),
                )
            }
            HelixMenu(expanded = menuOpen, onDismiss = closeMenu) {
                if (confirmSignOut) {
                    SignOutQuestion(
                        onCancel = { confirmSignOut = false },
                        onConfirm = {
                            closeMenu()
                            onSignOut()
                        },
                    )
                } else {
                    TreeMenuItems(
                        hostsLoading = hostsLoading,
                        inFullSpace = inFullSpace,
                        isXr = isXr,
                        treeVisible = treeVisible,
                        tabsVisible = tabsVisible,
                        canDetach = canDetach,
                        canUseTrackpad = canUseTrackpad,
                        onClose = closeMenu,
                        onRefresh = onRefresh,
                        onSnippets = onSnippets,
                        onSwitchSpace = onSwitchSpace,
                        onRecenter = onRecenter,
                        onTrackpad = onTrackpad,
                        onToggleTree = onToggleTree,
                        onToggleTabs = onToggleTabs,
                        onDetach = onDetach,
                        onSettings = onSettings,
                        onAskSignOut = { confirmSignOut = true },
                    )
                }
            }
        }
    }
}

@Suppress("FunctionNaming", "LongParameterList", "LongMethod") // Compose UI conventions.
@Composable
private fun HostPicker(
    hostName: String?,
    hostState: String?,
    hostOptions: List<LaunchHost>,
    hostSummary: (LaunchHost) -> String,
    hostsLoading: Boolean,
    hostsFailed: Boolean,
    selectedHost: TermixHost?,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    onPick: (TermixHost) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = when {
        hostName != null -> "$hostName, ${hostState ?: "Checking"}"
        hostsLoading -> "Checking"
        hostsFailed -> "Couldn't read the PCs"
        else -> "No PCs to stream from"
    }
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(CornerLarge))
                .clickable(role = Role.Button) { onOpenChange(true) }
                .heightIn(min = BarActionHeight)
                .semantics { contentDescription = "Stream PC" }
                .padding(start = 16.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = HelixText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                HelixIcons.ChevronDown,
                contentDescription = null,
                tint = HelixTextSecondary,
                modifier = Modifier.size(PickerIcon),
            )
        }
        HelixMenu(expanded = open, onDismiss = { onOpenChange(false) }) {
            if (hostOptions.isEmpty()) {
                val why = when {
                    hostsLoading -> "Checking"
                    hostsFailed -> "Couldn't read the PCs"
                    else -> "No PCs to stream from"
                }
                HelixMenuItem(why, onClick = {}, enabled = false)
            } else {
                hostOptions.forEach { launchHost ->
                    val host = launchHost.host
                    val selected = selectedHost != null && host.isSamePcAs(selectedHost)
                    HelixMenuItem(
                        label = host.displayName,
                        detail = hostSummary(launchHost),
                        icon = if (selected) HelixIcons.Check else null,
                        modifier = Modifier.semantics { contentDescription = "Stream from ${host.displayName}" },
                        onClick = {
                            onOpenChange(false)
                            onPick(host)
                        },
                    )
                }
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(HelixDivider))
            HelixMenuItem(
                label = if (hostsLoading) "Refreshing" else "Refresh PCs",
                enabled = !hostsLoading,
                onClick = {
                    onOpenChange(false)
                    onRefresh()
                },
            )
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun AlertsButton(alertCount: Int, onClick: () -> Unit) {
    val label = if (alertCount == 1) "1 alert" else "$alertCount alerts"
    val color = if (alertCount > 0) HelixWarning else HelixTextSecondary
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(CornerLarge))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = BarActionHeight)
            .semantics { contentDescription = "Alerts" }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(HelixIcons.Bell, contentDescription = null, tint = color, modifier = Modifier.size(BarIcon))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            color = color,
            maxLines = 1,
        )
    }
}

@Suppress("FunctionNaming", "LongParameterList") // Compose UI conventions.
@Composable
private fun TreeMenuItems(
    hostsLoading: Boolean,
    inFullSpace: Boolean,
    isXr: Boolean,
    treeVisible: Boolean,
    tabsVisible: Boolean,
    canDetach: Boolean,
    canUseTrackpad: Boolean,
    onClose: () -> Unit,
    onRefresh: () -> Unit,
    onSnippets: () -> Unit,
    onSwitchSpace: () -> Unit,
    onRecenter: () -> Unit,
    onTrackpad: () -> Unit,
    onToggleTree: () -> Unit,
    onToggleTabs: () -> Unit,
    onDetach: (String) -> Unit,
    onSettings: () -> Unit,
    onAskSignOut: () -> Unit,
) {
    MenuRow(
        if (hostsLoading) "Refreshing" else "Refresh everything",
        HelixIcons.Refresh,
        enabled = !hostsLoading,
    ) {
        onClose()
        onRefresh()
    }
    MenuRow("Snippets", HelixIcons.Code) {
        onClose()
        onSnippets()
    }
    if (isXr) {
        MenuRow(if (inFullSpace) "Switch to Home Space" else "Switch to Full Space", HelixIcons.Swap) {
            onClose()
            onSwitchSpace()
        }
        MenuRow("Recenter", HelixIcons.AllLights) {
            onClose()
            onRecenter()
        }
    }
    if (canUseTrackpad) {
        MenuRow("Use phone as trackpad", HelixIcons.Trackpad) {
            onClose()
            onTrackpad()
        }
    }
    MenuRow(if (treeVisible) "Hide the tree" else "Show the tree", HelixIcons.Host) {
        onClose()
        onToggleTree()
    }
    if (inFullSpace) {
        MenuRow(if (tabsVisible) FULL_SPACE_TABS_LABEL else FULL_SPACE_TABS_SHOW_LABEL, HelixIcons.FullSpace) {
            onClose()
            onToggleTabs()
        }
    }
    if (canDetach) {
        MenuRow("Detach terminal", HelixIcons.PopOut) {
            onClose()
            onDetach(DetachedPanelActivity.PANEL_TERMINAL)
        }
        MenuRow("Detach tree", HelixIcons.PopOut) {
            onClose()
            onDetach(DetachedPanelActivity.PANEL_WORKSPACE)
        }
        MenuRow("Detach stream", HelixIcons.PopOut) {
            onClose()
            onDetach(DetachedPanelActivity.PANEL_STREAM)
        }
    }
    MenuRow("Settings", HelixIcons.Settings) {
        onClose()
        onSettings()
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(1.dp).background(HelixDivider))
    HelixMenuItem("Sign out", onClick = onAskSignOut, icon = HelixIcons.Power, danger = true)
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun MenuRow(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    HelixMenuItem(label, onClick = onClick, icon = icon, enabled = enabled)
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun SignOutQuestion(onCancel: () -> Unit, onConfirm: () -> Unit) {
    Column(Modifier.padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Sign out of Helix?",
            style = MaterialTheme.typography.titleMedium,
            color = HelixText,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
        Text(
            "This ends the stream and closes the terminals. Text that is not saved is lost, in every window.",
            style = MaterialTheme.typography.bodyMedium,
            color = HelixTextSecondary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        HelixMenuItem("Cancel", onClick = onCancel)
        HelixMenuItem("Sign out", onClick = onConfirm, danger = true)
    }
}
