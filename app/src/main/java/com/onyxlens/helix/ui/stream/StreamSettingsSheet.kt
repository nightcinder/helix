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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.ui.parts.HelixMenuItem
import com.onyxlens.helix.ui.parts.HelixPicker
import com.onyxlens.helix.ui.state.AppListStatus
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.StreamViewportState
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixIcons

/** Path choices in display order with their short labels. */
private val PATH_OPTIONS = listOf(
    StreamTransportMode.AUTO to "Auto",
    StreamTransportMode.DIRECT_UDP to "UDP",
    StreamTransportMode.TAILNET to "Tailscale",
)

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
    uiState: StreamViewportState,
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
                    Icon(HelixIcons.Close, contentDescription = "Close stream settings")
                }
            }

            StreamDropdown(
                label = "Resolution",
                value = config.resolution.label,
                options = StreamResolution.entries,
                onSelect = viewModel::setResolution,
                modifier = Modifier.fillMaxWidth(),
                optionLabel = { it.label },
                optionDetail = { "${it.width}x${it.height} · ${it.recommendedBitrateKbps / 1000} Mbps" },
            )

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
                ForgetPairing(uiState, viewModel)
            }
        }
    }
}

/** Forgetting cannot be undone without the PIN on the host, so it asks first, in the same place. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun ForgetPairing(uiState: StreamViewportState, viewModel: StreamViewModel) {
    // A question nobody answered must not be waiting the next time the settings open.
    DisposableEffect(viewModel) { onDispose(viewModel::cancelForgetPairing) }
    val host = uiState.hostName ?: "this host"
    if (!uiState.confirmingForgetPairing) {
        HelixButton(
            label = "Forget pairing with $host",
            onClick = viewModel::requestForgetPairing,
            variant = HelixButtonVariant.Destructive,
            enabled = canForgetPairing(uiState.streamState.status),
        )
        return
    }
    Text(
        "Forget pairing with $host? Starting a stream will ask for a new PIN on the host.",
        style = MaterialTheme.typography.bodyLarge,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HelixButton("Cancel", viewModel::cancelForgetPairing, variant = HelixButtonVariant.Tertiary)
        HelixButton("Forget pairing", viewModel::confirmForgetPairing, variant = HelixButtonVariant.DestructiveConfirm)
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
                    activeBorderColor = scheme.outline,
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

/** Picks one of [options], from the launch card (app) and the settings sheet (resolution). */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
internal fun <T> StreamDropdown(
    label: String,
    value: String,
    options: List<T>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    optionLabel: (T) -> String,
    optionDetail: (T) -> String? = { null },
) {
    HelixPicker(label = label, value = value, modifier = modifier, enabled = enabled) { close ->
        options.forEach { option ->
            HelixMenuItem(
                label = optionLabel(option),
                detail = optionDetail(option),
                onClick = {
                    close()
                    onSelect(option)
                },
            )
        }
    }
}
