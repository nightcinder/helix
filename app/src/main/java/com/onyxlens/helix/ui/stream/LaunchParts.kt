@file:OptIn(ExperimentalLayoutApi::class)
@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.stream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors

private val TextWidth = 480.dp

/** The PCs to pick from, with [trailing] behind the last one. */
@Composable
internal fun HostRow(
    hosts: LaunchHosts,
    selectedId: Long?,
    onPick: (TermixHost) -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        hosts.choices.forEach { entry ->
            val selected = entry.host.id == selectedId
            val colors = helixItemColors(selected)
            Box(
                modifier = Modifier
                    .helixItem(colors, RoundedCornerShape(CornerLarge))
                    .selectable(selected = selected, role = Role.Button) { onPick(entry.host) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 18.dp)
                    .semantics { if (entry.isDown) contentDescription = "${entry.host.displayName}, off" },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        entry.host.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (selected) HelixText else HelixTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    hostStateLabel(entry.status)?.let { label ->
                        Text(
                            label,
                            style = MaterialTheme.typography.labelLarge,
                            color = HelixTextSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        trailing()
    }
}

/** A visible state for a host that is not known to be up, so an offline PC never looks ready. */
internal fun hostStateLabel(status: HostStatus): String? = when (status) {
    HostStatus.OFFLINE -> "Offline"
    HostStatus.SLEEPING -> "Asleep"
    HostStatus.UNKNOWN -> "Unknown"
    HostStatus.DEGRADED -> "Degraded"
    HostStatus.ONLINE -> null
}

/** A longer name than this breaks badly in the largest type on a narrow panel. */
private const val LONG_NAME = 11

@Composable
internal fun HostName(name: String, narrow: Boolean) {
    val type = MaterialTheme.typography
    Text(
        name,
        style = if (narrow && name.length > LONG_NAME) type.headlineLarge else type.displayLarge,
        color = HelixText,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { heading() },
    )
}

/** One sentence that says what is going on, a second that says what it means, and the error itself if that helps. */
@Composable
internal fun Message(title: String, detail: String?, technical: String? = null) {
    Column(
        modifier = Modifier.widthIn(max = TextWidth),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.headlineLarge,
            color = HelixText,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        if (!detail.isNullOrBlank()) {
            Text(
                detail,
                style = MaterialTheme.typography.bodyLarge,
                color = HelixTextSecondary,
                textAlign = TextAlign.Center,
            )
        }
        if (!technical.isNullOrBlank()) Quiet(technical, Modifier.padding(top = 8.dp))
    }
}

@Composable
internal fun Quiet(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = HelixTextSecondary,
        textAlign = TextAlign.Center,
        modifier = modifier.widthIn(max = TextWidth),
    )
}

/** The one primary action, 64 high with large text: the button everybody came for. */
@Composable
internal fun BigButton(label: String, onClick: () -> Unit, pending: Boolean = false) {
    val type = MaterialTheme.typography
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme,
        shapes = MaterialTheme.shapes,
        typography = type.copy(labelLarge = type.titleLarge),
    ) {
        HelixButton(
            label = label,
            onClick = onClick,
            modifier = Modifier.heightIn(min = 64.dp).widthIn(min = 132.dp),
            pending = pending,
        )
    }
}
