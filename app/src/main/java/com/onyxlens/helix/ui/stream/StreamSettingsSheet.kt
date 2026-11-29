package com.onyxlens.helix.ui.stream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.WebSocketCapabilityStatus
import com.onyxlens.helix.ui.state.AppListStatus
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.theme.AmberAccent
import com.onyxlens.helix.ui.theme.CornerSmall
import com.onyxlens.helix.ui.theme.EmeraldAccent
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant

/** Path choices in display order with their short labels. */
private val PATH_OPTIONS = listOf(
    StreamTransportMode.AUTO to "Auto",
    StreamTransportMode.DIRECT_UDP to "UDP",
    StreamTransportMode.WEBSOCKET_443 to "WS 443",
)

/** The WS 443 probe result as one caption line; null until a probe has run (no "ready to probe" noise). */
internal fun wsProbeCaption(status: WebSocketCapabilityStatus): String? = when (status) {
    WebSocketCapabilityStatus.Unknown -> null
    WebSocketCapabilityStatus.Checking -> "WS 443: probing..."
    is WebSocketCapabilityStatus.Available -> "WS 443: available" + (status.hostName?.let { " ($it)" } ?: "")
    WebSocketCapabilityStatus.AuthRequired -> "WS 443: auth required"
    is WebSocketCapabilityStatus.Unavailable -> "WS 443: ${status.reason}"
}

/** The forget-pairing action only makes sense while no session is running or starting. */
internal fun canForgetPairing(status: StreamConnectionStatus): Boolean =
    status == StreamConnectionStatus.Disconnected || status == StreamConnectionStatus.Error

/**
 * Stream settings, in the order the user reaches for them: resolution, display, codec, path, clipboard, then
 * the destructive pairing section on its own.
 */
@Composable
internal fun StreamSettingsSheet(
    viewModel: StreamViewModel,
    uiState: StreamUiState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val config = uiState.config
    val display = uiState.appPicker.catalog?.virtualDisplay?.takeIf { it.capable && uiState.appPicker.status == AppListStatus.Loaded }
    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Stream settings",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Close stream settings")
                }
            }

            StreamDropdown(
                label = "Resolution",
                value = config.resolution.label,
                options = StreamResolution.entries,
                onSelect = viewModel::setResolution,
                modifier = Modifier.fillMaxWidth(),
            ) { resolution ->
                Column {
                    Text(resolution.label, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${resolution.width}x${resolution.height} · ${resolution.recommendedBitrateKbps / 1000} Mbps",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (display != null) {
                SettingsGroup("Display") {
                    Text(
                        "Virtual display ${if (display.driverReady) "ready" else "driver not ready"}" +
                            if (display.hdrCapable) " · HDR capable" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SettingsGroup("Codec") {
                SegmentedChoice(
                    options = StreamCodec.entries.map { it to it.name },
                    selected = config.codec,
                    onSelect = viewModel::setCodec,
                )
            }

            SettingsGroup("Path") {
                SegmentedChoice(
                    options = PATH_OPTIONS,
                    selected = config.transportMode,
                    onSelect = viewModel::setTransportMode,
                )
                wsProbeCaption(uiState.wsCapabilityStatus)?.let { caption ->
                    val color = when (uiState.wsCapabilityStatus) {
                        is WebSocketCapabilityStatus.Available -> EmeraldAccent
                        WebSocketCapabilityStatus.Checking, WebSocketCapabilityStatus.AuthRequired -> AmberAccent
                        is WebSocketCapabilityStatus.Unavailable -> MaterialTheme.colorScheme.error
                        WebSocketCapabilityStatus.Unknown -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(caption, style = MaterialTheme.typography.bodyMedium, color = color)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Clipboard auto-sync",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = uiState.clipboardState.autoSyncEnabled,
                    onCheckedChange = { viewModel.toggleAutoSyncClipboard(it) },
                )
            }
            uiState.clipboardState.lastError?.let { clipErr ->
                Text(clipErr, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(8.dp))

            SettingsGroup("Pairing") {
                HelixButton(
                    label = "Forget pairing with ${uiState.hostName ?: "host"}",
                    onClick = viewModel::requestForgetPairing,
                    variant = HelixButtonVariant.Destructive,
                    enabled = canForgetPairing(uiState.streamState.status),
                )
            }
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun <T> SegmentedChoice(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = scheme.primaryContainer,
                    activeContentColor = scheme.onPrimaryContainer,
                    activeBorderColor = Color.Transparent,
                    inactiveContainerColor = Color.Transparent,
                    inactiveContentColor = scheme.onSurface,
                    inactiveBorderColor = scheme.outline,
                ),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

/** Read-only dropdown field used by the launch card (app) and the settings sheet (resolution). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> StreamDropdown(
    label: String,
    value: String,
    options: List<T>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    optionContent: @Composable (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { expanded = !expanded && enabled },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            enabled = enabled,
            label = { Text(label) },
            textStyle = MaterialTheme.typography.bodyLarge,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded && enabled) },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
            shape = RoundedCornerShape(CornerSmall),
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { optionContent(option) },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                )
            }
        }
    }
}
