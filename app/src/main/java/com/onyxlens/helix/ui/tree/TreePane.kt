package com.onyxlens.helix.ui.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixFontFamily
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixSelected
import com.onyxlens.helix.ui.theme.HelixOnAction
import com.onyxlens.helix.ui.theme.HelixStatus
import com.onyxlens.helix.ui.theme.HelixStatusDot
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.HelixWarning
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors
import com.onyxlens.helix.ui.toHelixStatus

/**
 * The connection tree (hosts > stacks > containers). Row tap expands (or opens logs for a container);
 * everything else lives in the per-row overflow menu.
 */
@Composable
fun TreePane(
    rows: List<TreeRow>,
    loadingHosts: Set<Long>,
    snippets: List<TermixSnippet>,
    highlightKeys: Set<String>,
    onTap: (TreeRow) -> Unit,
    onAction: (TreeNode, NodeAction) -> Unit,
    /** Null while one runs: there is one run at a time. */
    onRunSnippet: ((hostId: Long, snippetId: Long) -> Unit)?,
    modifier: Modifier = Modifier,
    filter: String = "",
    onFilterChange: (String) -> Unit = {},
    onRequestConfirm: ((TreeNode, NodeAction) -> Unit)? = null,
    houseSelected: Boolean = false,
    /** Under the name of House. Null while no house says anything. */
    houseSummary: String? = null,
    /** Null: this build has no House, so there is no row for it. */
    onOpenHouse: (() -> Unit)? = null,
) {
    Surface(modifier) {
      Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = filter,
            onValueChange = onFilterChange,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            placeholder = { Text("Filter hosts") },
            leadingIcon = { Icon(HelixIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            trailingIcon = {
                if (filter.isNotEmpty()) {
                    IconButton(onClick = { onFilterChange("") }) {
                        Icon(HelixIcons.Close, contentDescription = "Clear filter", modifier = Modifier.size(18.dp))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(CornerMedium),
        )
        // House is no host: it has no address, no status and no menu, so it is a row of its own above them.
        if (onOpenHouse != null && houseMatches(filter)) HouseRow(houseSelected, houseSummary, onOpenHouse)
        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (filter.isBlank()) "No hosts yet. Check the Termix session." else "No hosts match \"$filter\".",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp),
            ) {
                items(rows, key = { it.node.key }) { row ->
                    TreeRowItem(
                        row = row,
                        loading = row.node is TreeNode.Host && row.node.hostId in loadingHosts,
                        highlighted = row.node.key in highlightKeys,
                        snippets = snippets,
                        onTap = { onTap(row) },
                        onAction = { onAction(row.node, it) },
                        onRunSnippet = onRunSnippet,
                        onRequestConfirm = onRequestConfirm?.let { cb -> { action -> cb(row.node, action) } },
                    )
                }
            }
        }
      }
    }
}

private const val HOUSE_LABEL = "House"

internal fun houseMatches(filter: String): Boolean = HOUSE_LABEL.contains(filter.trim(), ignoreCase = true)

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun HouseRow(selected: Boolean, summary: String?, onOpen: () -> Unit) {
    val colors = helixItemColors(selected)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .helixItem(colors, RoundedCornerShape(CornerMedium))
            .selectable(selected = selected, role = Role.Button, onClick = onOpen)
            .heightIn(min = DockTouchTarget)
            // The room the arrow takes in the rows below.
            .padding(start = 32.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(HelixIcons.House, contentDescription = null, tint = HelixTextStrong, modifier = Modifier.size(18.dp))
        Column(Modifier.padding(vertical = 8.dp)) {
            Text(
                HOUSE_LABEL,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.content,
            )
            if (summary != null) {
                Text(summary, style = MaterialTheme.typography.labelSmall, color = colors.secondary, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Surface(modifier: Modifier, content: @Composable () -> Unit) {
    androidx.compose.material3.Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.background,
        content = content,
    )
}

@Composable
private fun TreeRowItem(
    row: TreeRow,
    loading: Boolean,
    highlighted: Boolean,
    snippets: List<TermixSnippet>,
    onTap: () -> Unit,
    onAction: (NodeAction) -> Unit,
    onRunSnippet: ((Long, Long) -> Unit)?,
    onRequestConfirm: ((NodeAction) -> Unit)? = null,
) {
    val node = row.node
    var pendingConfirm by remember { mutableStateOf<NodeAction?>(null) }
    pendingConfirm?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            title = { Text(actionLabel(node, action)) },
            text = { Text(confirmationMessage(node)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingConfirm = null
                    onAction(action)
                }) { Text("Confirm", color = HelixError) }
            },
            dismissButton = { TextButton(onClick = { pendingConfirm = null }) { Text("Cancel") } },
        )
    }
    val triggerAction: (NodeAction) -> Unit = { action ->
        if (needsConfirmation(node, action)) {
            if (onRequestConfirm != null) onRequestConfirm(action) else pendingConfirm = action
        } else {
            onAction(action)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(CornerMedium))
            .background(if (highlighted) HelixSelected else Color.Transparent)
            .clickable(onClick = onTap)
            .padding(start = (8 + row.depth * 14).dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (row.expandable) {
                Icon(
                    imageVector = if (row.expanded) HelixIcons.ChevronDown else HelixIcons.ChevronRight,
                    contentDescription = if (row.expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        when (node) {
            is TreeNode.Host -> Icon(HelixIcons.Host, null, tint = HelixTextStrong, modifier = Modifier.size(18.dp))
            is TreeNode.Stack -> Icon(HelixIcons.Stack, null, tint = HelixTextStrong, modifier = Modifier.size(18.dp))
            is TreeNode.Container -> HelixStatusDot(
                if (node.container.isRunning) HelixStatus.Healthy else HelixStatus.Error,
            )
        }
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                text = node.label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (node is TreeNode.Container) FontWeight.Normal else FontWeight.SemiBold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = when (node) {
                is TreeNode.Host -> node.host.displayAddress
                is TreeNode.Stack -> "${node.running}/${node.total} running"
                is TreeNode.Container -> node.container.image
            }
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = if (node is TreeNode.Stack) HelixFontFamily else FontFamily.Monospace,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (node is TreeNode.Host) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = HelixAction)
            } else {
                HelixStatusDot(node.status.toHelixStatus())
            }
        }
        InlineRowQuickActions(node = node, onTriggerAction = triggerAction)
        NodeOverflowMenu(
            node = node,
            snippets = snippets,
            onTriggerAction = triggerAction,
            onRunSnippet = onRunSnippet,
        )
    }
}

@Composable
private fun InlineRowQuickActions(
    node: TreeNode,
    onTriggerAction: (NodeAction) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        when (node) {
            is TreeNode.Host -> {
                if (node.host.enableTerminal) {
                    QuickActionIcon(HelixIcons.Terminal, "SSH Terminal", HelixTextStrong) {
                        onTriggerAction(NodeAction.TERMINAL)
                    }
                }
                QuickActionIcon(
                    HelixIcons.Screen,
                    if (isStreamHost(node.host)) "Stream Desktop (recommended)" else "Stream Desktop",
                    HelixTextStrong,
                    primary = isStreamHost(node.host),
                ) {
                    onTriggerAction(NodeAction.STREAM)
                }
                QuickActionIcon(HelixIcons.Folder, "Files (SFTP)", HelixTextStrong) {
                    onTriggerAction(NodeAction.FILES)
                }
                if (canWake(node.host, node.status)) {
                    QuickActionIcon(HelixIcons.Power, "Wake on LAN", HelixWarning) {
                        onTriggerAction(NodeAction.WAKE)
                    }
                }
            }
            is TreeNode.Container -> {
                QuickActionIcon(HelixIcons.File, "Logs", HelixTextStrong) {
                    onTriggerAction(NodeAction.LOGS)
                }
                if (node.container.isRunning) {
                    QuickActionIcon(HelixIcons.Terminal, "Docker Console", HelixTextStrong) {
                        onTriggerAction(NodeAction.TERMINAL)
                    }
                    QuickActionIcon(HelixIcons.Refresh, "Restart", HelixTextStrong) {
                        onTriggerAction(NodeAction.RESTART)
                    }
                    QuickActionIcon(HelixIcons.Stop, "Stop", HelixError) {
                        onTriggerAction(NodeAction.STOP)
                    }
                } else {
                    QuickActionIcon(HelixIcons.Play, "Start", HelixTextStrong) {
                        onTriggerAction(NodeAction.START)
                    }
                }
            }
            is TreeNode.Stack -> {
                QuickActionIcon(HelixIcons.Play, "Up", HelixTextStrong) {
                    onTriggerAction(NodeAction.UP)
                }
                QuickActionIcon(HelixIcons.Refresh, "Restart", HelixTextStrong) {
                    onTriggerAction(NodeAction.RESTART)
                }
                QuickActionIcon(HelixIcons.Stop, "Down", HelixError) {
                    onTriggerAction(NodeAction.STOP)
                }
            }
        }
    }
}

@Composable
private fun QuickActionIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tint: Color,
    /** The one recommended action in the tree. It gets the action fill: a tint alone is too close to the rest. */
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (primary) HelixAction else Color.Transparent,
            contentColor = if (primary) HelixOnAction else tint,
        ),
        modifier = Modifier.size(30.dp),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun NodeOverflowMenu(
    node: TreeNode,
    snippets: List<TermixSnippet>,
    onTriggerAction: (NodeAction) -> Unit,
    onRunSnippet: ((Long, Long) -> Unit)?,
) {
    var open by remember { mutableStateOf(false) }
    var snippetMode by remember { mutableStateOf(false) }
    val close = {
        open = false
        snippetMode = false
    }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(32.dp)) {
            Icon(
                HelixIcons.More,
                contentDescription = "Actions for ${node.label}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = close) {
            if (snippetMode) {
                DropdownMenuItem(text = { Text("Back") }, onClick = { snippetMode = false })
                if (snippets.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("No snippets in Termix", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        onClick = close,
                    )
                }
                snippets.forEach { snippet ->
                    DropdownMenuItem(
                        text = { Text(snippet.name) },
                        enabled = onRunSnippet != null,
                        onClick = {
                            onRunSnippet?.invoke(node.hostId, snippet.id)
                            close()
                        },
                    )
                }
            } else {
                actionsFor(node).forEach { action ->
                    DropdownMenuItem(
                        text = { Text(actionLabel(node, action)) },
                        onClick = {
                            close()
                            onTriggerAction(action)
                        },
                    )
                }
                if (node is TreeNode.Host) {
                    DropdownMenuItem(
                        text = { Text(if (onRunSnippet == null) "A snippet is running" else "Run snippet…") },
                        enabled = onRunSnippet != null,
                        onClick = { snippetMode = true },
                    )
                }
            }
        }
    }
}
