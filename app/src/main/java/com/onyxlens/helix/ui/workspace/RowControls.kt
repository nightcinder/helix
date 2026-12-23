@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.workspace

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixControl
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTextStrong

import androidx.compose.ui.graphics.vector.ImageVector

/** A quiet button in a row. [of] names the row for a screen reader, which would otherwise hear "Logs" ten times. */
@Composable
internal fun RowButton(
    label: String,
    of: String?,
    color: Color = HelixTextStrong,
    enabled: Boolean = true,
    flushStart: Boolean = false,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(CornerMedium),
        colors = ButtonDefaults.textButtonColors(contentColor = color, disabledContentColor = HelixTextSecondary),
        contentPadding = PaddingValues(start = if (flushStart) 0.dp else 12.dp, end = 12.dp),
        modifier = Modifier
            .heightIn(min = DockTouchTarget)
            .semantics { if (of != null) contentDescription = "$label, $of" },
    ) { Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
}

/** The one that does it, after the question. */
@Composable
internal fun ConfirmButton(label: String, of: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        shape = RoundedCornerShape(CornerMedium),
        colors = ButtonDefaults.textButtonColors(containerColor = HelixControl, contentColor = HelixError),
        contentPadding = PaddingValues(horizontal = 16.dp),
        modifier = Modifier.heightIn(min = DockTouchTarget).semantics { contentDescription = "$label $of now" },
    ) { Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
}

@Composable
internal fun RowIcon(
    icon: ImageVector,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(DockTouchTarget)) {
        Icon(icon, contentDescription = description, tint = HelixTextStrong, modifier = Modifier.size(20.dp))
    }
}
