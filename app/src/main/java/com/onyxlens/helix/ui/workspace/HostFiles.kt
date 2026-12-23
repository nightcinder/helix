@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.workspace

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.state.WorkspaceUiState
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTextStrong

internal fun LazyListScope.files(workspace: WorkspaceUiState?, viewModel: WorkspaceViewModel) {
    if (workspace == null) return
    item(key = "path") {
        val atRoot = workspace.sftpCurrentPath.trimEnd('/').isEmpty()
        Row(
            modifier = Modifier.heightIn(min = DockTouchTarget),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(
                onClick = { viewModel.browseDirectory(parentPath(workspace.sftpCurrentPath)) },
                enabled = !atRoot,
                modifier = Modifier.size(DockTouchTarget),
            ) { Icon(HelixIcons.ArrowUp, contentDescription = "Up one folder", modifier = Modifier.size(20.dp)) }
            Text(
                workspace.sftpCurrentPath,
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = HelixTextStrong,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
        }
    }
    val error = workspace.filesError
    when {
        workspace.sftpEntries.isEmpty() && workspace.filesLoading -> item(key = "files-loading") { LoadingRows() }
        error != null -> item(key = "files-error") {
            LoadFailed("Could not open ${workspace.askedPath}. $error", viewModel::refresh)
        }
        workspace.sftpEntries.isEmpty() -> item(key = "files-empty") { Quiet("This folder is empty.") }
    }
    items(workspace.sftpEntries, key = { "file-" + it.path }) { entry ->
        FileRow(entry) { if (entry.isDirectory) viewModel.browseDirectory(entry.path) else viewModel.openFile(entry) }
    }
}

@Composable
private fun FileRow(entry: SftpEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .tile()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (entry.isDirectory) HelixIcons.Folder else HelixIcons.File,
            contentDescription = if (entry.isDirectory) "Folder" else "File",
            tint = HelixTextSecondary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            entry.name,
            style = MaterialTheme.typography.titleMedium,
            color = HelixText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        modifiedLabel(entry.modifiedEpochMs, System.currentTimeMillis())?.let { Quiet(it) }
    }
}

internal fun parentPath(path: String): String = path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
