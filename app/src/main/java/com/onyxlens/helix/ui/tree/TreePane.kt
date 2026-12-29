@file:Suppress("TooManyFunctions") // Search, rows, menus and status share one pane.

package com.onyxlens.helix.ui.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.ui.parts.HelixMenu
import com.onyxlens.helix.ui.parts.HelixMenuItem
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixEdge
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.HelixWarning
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors

private val RowHeight = 48.dp
private val RowGap = 8.dp
private val RowStep = 24.dp
private val SearchIconSize = 20.dp
private val ChevronSize = 18.dp
private const val CHEVRON_OPEN_DEGREES = 90f
private const val STATE_MAX_LINES = 1

/**
 * The Tree pane: the drawn search field and one-line rows for House, Media, hosts, stacks and containers.
 * Row actions live only in each row's own menu; destructive ones ask under the row.
 */
@Suppress("FunctionNaming", "CyclomaticComplexMethod", "LongMethod") // Compose UI conventions; one pane.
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
    houseSelected: Boolean = false,
    /** Under the name of House. Null while no house says anything. */
    houseSummary: String? = null,
    /** Null: this build has no House row at all. */
    onOpenHouse: (() -> Unit)? = null,
    mediaSelected: Boolean = false,
    /** What plays, or why nothing does. */
    mediaSummary: String? = null,
    /** Null: this window has no Media. */
    onOpenMedia: (() -> Unit)? = null,
    /** False in a window with no desktop viewer, so the menu has no action that does nothing. */
    desktopAvailable: Boolean = true,
    /** True while the first host list is still being read. */
    hostsLoading: Boolean = false,
    /** Why the host read failed, when it did. */
    hostError: String? = null,
    /** Bare-pane callers can pass the place children directly. */
    houseRooms: List<TreeHouseRoom> = emptyList(),
    houseExpanded: Boolean = false,
    mediaSources: List<TreeMediaSource> = emptyList(),
    mediaExpanded: Boolean = false,
) {
    val displayRows = remember(
        rows, filter, onOpenHouse, onOpenMedia, houseSummary, mediaSummary,
        houseRooms, houseExpanded, mediaSources, mediaExpanded, houseSelected, mediaSelected,
    ) {
        withPlaceRows(
            rows = rows,
            filter = filter,
            houseSelected = houseSelected,
            houseSummary = houseSummary,
            onOpenHouse = onOpenHouse,
            mediaSelected = mediaSelected,
            mediaSummary = mediaSummary,
            onOpenMedia = onOpenMedia,
            houseRooms = houseRooms,
            houseExpanded = houseExpanded,
            mediaSources = mediaSources,
            mediaExpanded = mediaExpanded,
        )
    }
    val hasHostRows = displayRows.any { it.node is TreeNode.Host }
    val legacyPlaces = rows.none { it.node is TreeNode.House || it.node is TreeNode.Media }
    val handleTap: (TreeRow) -> Unit = { row ->
        val node = row.node
        when {
            legacyPlaces && node is TreeNode.House && onOpenHouse != null -> onOpenHouse()
            legacyPlaces && node is TreeNode.Media && onOpenMedia != null -> onOpenMedia()
            else -> onTap(row)
        }
    }
    val emptyMessage = when {
        filter.isNotBlank() && displayRows.isEmpty() -> "Nothing matches $filter"
        displayRows.isEmpty() && hostsLoading -> null
        displayRows.isEmpty() && hostError != null -> null
        displayRows.isEmpty() -> "No hosts yet. Check the Termix session."
        !hasHostRows && filter.isBlank() && hostError == null && !hostsLoading ->
            "No hosts yet. Check the Termix session."
        !hasHostRows && filter.isBlank() && hostError != null -> null
        !hasHostRows && filter.isBlank() && hostsLoading -> null
        else -> null
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(HelixPanel)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 8.dp),
    ) {
        SearchField(value = filter, onValueChange = onFilterChange, modifier = Modifier.padding(top = 8.dp))
        when {
            displayRows.isEmpty() && hostsLoading -> TreeStatus("Checking", loading = true)
            displayRows.isEmpty() && hostError != null -> TreeStatus("Can't reach Termix", detail = hostError)
            emptyMessage != null && hasHostRows -> TreeEmptyText(emptyMessage)
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(RowGap),
            ) {
                items(displayRows, key = { rowKey(it) }) { row ->
                    TreeRowItem(
                        row = row,
                        loading = row.loading || (row.node is TreeNode.Host && row.node.hostId in loadingHosts),
                        highlighted = row.node.key in highlightKeys ||
                            (row.node is TreeNode.House && houseSelected) ||
                            (row.node is TreeNode.Media && mediaSelected),
                        snippets = snippets,
                        onTap = { handleTap(row) },
                        onAction = { onAction(row.node, it) },
                        onRunSnippet = onRunSnippet,
                        desktopAvailable = desktopAvailable,
                    )
                }
                if (emptyMessage != null) {
                    item(key = "__empty__") { TreeEmptyText(emptyMessage) }
                }
                if (displayRows.none { it.node is TreeNode.Host }) {
                    if (hostsLoading) {
                        item(key = "__loading__") { TreeStatus("Checking", loading = true) }
                    } else if (hostError != null) {
                        item(key = "__host_error__") { TreeStatus("Can't reach Termix", detail = hostError) }
                    }
                }
            }
        }
    }
}

private fun rowKey(row: TreeRow): String = "${row.node.key}@${row.depth}"

@Suppress("CyclomaticComplexMethod") // House and Media legacy rows mirror the model branches.
private fun withPlaceRows(
    rows: List<TreeRow>,
    filter: String,
    houseSelected: Boolean,
    houseSummary: String?,
    onOpenHouse: (() -> Unit)?,
    mediaSelected: Boolean,
    mediaSummary: String?,
    onOpenMedia: (() -> Unit)?,
    houseRooms: List<TreeHouseRoom>,
    houseExpanded: Boolean,
    mediaSources: List<TreeMediaSource>,
    mediaExpanded: Boolean,
): List<TreeRow> {
    if (rows.any { it.node is TreeNode.House || it.node is TreeNode.Media }) return rows
    val prefix = mutableListOf<TreeRow>()
    val houseSub = houseRooms.any { rowMatches(it.name, filter) }
    if (onOpenHouse != null && (rowMatches(HOUSE_LABEL, filter) || houseSub)) {
        val open = if (filter.isBlank()) houseExpanded else houseSub
        prefix += TreeRow(
            node = TreeNode.House(houseSummary, houseRooms.size),
            depth = 0,
            expandable = houseRooms.isNotEmpty(),
            expanded = open,
            stateText = houseSummary.orEmpty(),
            showChevron = houseRooms.isNotEmpty(),
        )
        if (open) {
            houseRooms.forEach { room ->
                prefix += TreeRow(
                    node = TreeNode.Room(room.id, room.name, room.summary),
                    depth = 1,
                    expandable = false,
                    expanded = false,
                    stateText = room.summary,
                )
            }
        }
    }
    val mediaSub = mediaSources.any { rowMatches(it.name, filter) }
    if (onOpenMedia != null && (rowMatches(MEDIA_LABEL, filter) || mediaSub)) {
        val open = if (filter.isBlank()) mediaExpanded else mediaSub
        prefix += TreeRow(
            node = TreeNode.Media(mediaSummary, mediaSources.size),
            depth = 0,
            expandable = mediaSources.isNotEmpty(),
            expanded = open,
            stateText = mediaSummary.orEmpty(),
            showChevron = mediaSources.isNotEmpty(),
        )
        if (open) {
            mediaSources.forEach { source ->
                prefix += TreeRow(
                    node = TreeNode.MediaSource(source.choice, source.name, source.summary),
                    depth = 1,
                    expandable = false,
                    expanded = false,
                    stateText = source.summary,
                )
            }
        }
    }
    return prefix + rows
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun SearchField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(CornerMedium)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = HelixText),
        cursorBrush = SolidColor(HelixAction),
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = "Find a host or container" },
        decorationBox = { inner ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = RowHeight)
                    .clip(shape)
                    .background(HelixTile)
                    .then(
                        if (focused) Modifier.border(2.dp, HelixAction, shape)
                        else Modifier.border(HelixEdge.Tile, shape),
                    )
                    .padding(start = 16.dp, end = if (value.isNotEmpty()) 4.dp else 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    HelixIcons.Search,
                    contentDescription = null,
                    tint = HelixTextSecondary,
                    modifier = Modifier.size(SearchIconSize),
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            "Find a host or container",
                            style = MaterialTheme.typography.bodyLarge,
                            color = HelixTextSecondary,
                            maxLines = 1,
                        )
                    }
                    inner()
                }
                if (value.isNotEmpty()) {
                    IconButton(onClick = { onValueChange("") }, modifier = Modifier.size(RowHeight)) {
                        Icon(
                            HelixIcons.Close,
                            contentDescription = "Clear filter",
                            tint = HelixTextSecondary,
                            modifier = Modifier.size(SearchIconSize),
                        )
                    }
                }
            }
        },
    )
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun TreeEmptyText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = HelixTextSecondary,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun TreeStatus(title: String, detail: String? = null, loading: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = HelixAction)
        }
        Column {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = HelixTextStrong)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = HelixTextSecondary)
            }
        }
    }
}

internal const val HOUSE_LABEL = "House"
internal const val MEDIA_LABEL = "Media"

internal fun rowMatches(label: String, filter: String): Boolean = label.contains(filter.trim(), ignoreCase = true)

@Composable
private fun TreeRowItem(
    row: TreeRow,
    loading: Boolean,
    highlighted: Boolean,
    snippets: List<TermixSnippet>,
    onTap: () -> Unit,
    onAction: (NodeAction) -> Unit,
    onRunSnippet: ((Long, Long) -> Unit)?,
    desktopAvailable: Boolean,
) {
    val node = row.node
    var pendingConfirm by remember { mutableStateOf<NodeAction?>(null) }
    val triggerAction: (NodeAction) -> Unit = { action ->
        if (needsConfirmation(node, action)) pendingConfirm = action else onAction(action)
    }
    Column {
        TreeRowLine(
            row = row,
            loading = loading,
            highlighted = highlighted,
            snippets = snippets,
            onTap = onTap,
            onTriggerAction = triggerAction,
            onRunSnippet = onRunSnippet,
            desktopAvailable = desktopAvailable,
        )
        pendingConfirm?.let { action ->
            // Under the row that asked. The row keeps its place, so a second press lands on it, not on the answer.
            TreeQuestion(
                node = node,
                action = action,
                onConfirm = {
                    pendingConfirm = null
                    onAction(action)
                },
                onCancel = { pendingConfirm = null },
            )
        }
    }
}

@Suppress("FunctionNaming", "CyclomaticComplexMethod", "LongMethod") // Compose UI conventions; one row.
@Composable
private fun TreeRowLine(
    row: TreeRow,
    loading: Boolean,
    highlighted: Boolean,
    snippets: List<TermixSnippet>,
    onTap: () -> Unit,
    onTriggerAction: (NodeAction) -> Unit,
    onRunSnippet: ((Long, Long) -> Unit)?,
    desktopAvailable: Boolean,
) {
    val node = row.node
    val colors = helixItemColors(highlighted, idleContainer = Color.Transparent)
    val nameColor = when {
        row.stateWarning -> HelixWarning
        highlighted -> HelixText
        else -> HelixTextStrong
    }
    val stateColor = when {
        row.stateWarning -> HelixWarning
        highlighted -> HelixTextStrong
        else -> HelixTextSecondary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowHeight)
            .helixItem(colors, RoundedCornerShape(CornerMedium)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = RowHeight)
                .selectable(selected = highlighted, role = Role.Button, onClick = onTap)
                .padding(start = (8 + row.depth * 24).dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(ChevronSize), contentAlignment = Alignment.Center) {
                if (row.showChevron) {
                    Icon(
                        HelixIcons.ChevronRight,
                        contentDescription = if (row.expanded) "Collapse ${node.label}" else "Expand ${node.label}",
                        tint = HelixTextSecondary,
                        modifier = Modifier
                            .size(ChevronSize)
                            .graphicsLayer { rotationZ = if (row.expanded) CHEVRON_OPEN_DEGREES else 0f },
                    )
                }
            }
            Text(
                text = node.label,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (row.depth == 0) FontWeight.Medium else FontWeight.Normal,
                ),
                color = nameColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = HelixAction)
                }
                if (row.stateText.isNotBlank()) {
                    Text(
                        text = row.stateText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = stateColor,
                        maxLines = STATE_MAX_LINES,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (actionsFor(node, desktopAvailable).isNotEmpty() || node is TreeNode.Host) {
            NodeOverflowMenu(
                node = node,
                snippets = snippets,
                onTriggerAction = onTriggerAction,
                onRunSnippet = onRunSnippet,
                desktopAvailable = desktopAvailable,
            )
        }
    }
}

@Composable
private fun NodeOverflowMenu(
    node: TreeNode,
    snippets: List<TermixSnippet>,
    onTriggerAction: (NodeAction) -> Unit,
    onRunSnippet: ((Long, Long) -> Unit)?,
    desktopAvailable: Boolean,
) {
    var open by remember { mutableStateOf(false) }
    var snippetMode by remember { mutableStateOf(false) }
    val close = {
        open = false
        snippetMode = false
    }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(RowHeight)) {
            Icon(
                HelixIcons.More,
                contentDescription = "Actions for ${node.label}",
                tint = HelixTextStrong,
                modifier = Modifier.size(SearchIconSize),
            )
        }
        HelixMenu(expanded = open, onDismiss = close) {
            if (snippetMode) {
                SnippetMenu(node, snippets, onRunSnippet = onRunSnippet, onClose = close) { snippetMode = false }
            } else {
                ActionMenu(node, desktopAvailable) { action ->
                    close()
                    onTriggerAction(action)
                }
                if (node is TreeNode.Host) {
                    if (onRunSnippet == null) {
                        HelixMenuItem("A snippet is running", onClick = {}, enabled = false)
                    } else {
                        HelixMenuItem("Snippets", icon = HelixIcons.Code, onClick = { snippetMode = true })
                    }
                }
            }
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun ActionMenu(
    node: TreeNode,
    desktopAvailable: Boolean,
    onAction: (NodeAction) -> Unit,
) {
    actionsFor(node, desktopAvailable).forEach { action ->
        HelixMenuItem(
            actionLabel(node, action),
            onClick = { onAction(action) },
            danger = action == NodeAction.STOP,
        )
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun SnippetMenu(
    node: TreeNode,
    snippets: List<TermixSnippet>,
    onRunSnippet: ((Long, Long) -> Unit)?,
    onClose: () -> Unit,
    onBack: () -> Unit,
) {
    HelixMenuItem("Back", onClick = onBack, icon = HelixIcons.Back)
    if (snippets.isEmpty()) HelixMenuItem("No snippets in Termix", onClick = onClose, enabled = false)
    snippets.forEach { snippet ->
        HelixMenuItem(
            snippet.name,
            enabled = onRunSnippet != null,
            onClick = {
                onRunSnippet?.invoke(node.hostId, snippet.id)
                onClose()
            },
        )
    }
}
