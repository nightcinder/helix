@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.settings

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.ui.parts.HelixTabs
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.StreamViewportState
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant

/** Under this the names of three tabs beside each other are cut off. */
private val TabsMinWidth = 280.dp

@Composable
internal fun StreamPage(ui: StreamViewportState, viewModel: StreamViewModel) {
    val now = streamNow(ui)
    now.note?.let { SettingsNote(it) }
    val config = ui.config
    if (now == StreamNow.OTHER_PC) {
        FactRow("Resolution", sizeAndRate(config.resolution, config.bitrateKbps))
        FactRow("Video format", config.codec.label)
        STREAM_PATHS.firstOrNull { it.first == config.transportMode }?.let { FactRow("Connection", it.second) }
    } else {
        StreamChoices(config, viewModel)
    }
    val clipboard = ui.clipboardState
    SwitchTile(
        title = "Clipboard sync",
        note = if (clipboard.autoSyncEnabled) "Sends what you copy here to the PC" else "Off",
        checked = clipboard.autoSyncEnabled,
        onChange = viewModel::toggleAutoSyncClipboard,
    )
    clipboard.lastError?.let { ProblemNote(it) }
    ui.hostName?.let { PairingTile(it, ui, viewModel) }
    virtualDisplayWord(ui.appPicker)?.let { FactRow("Virtual display", it) }
}

/** A choice that is made already is not made again: it would restart a running stream for nothing. */
@Composable
private fun StreamChoices(config: StreamConfig, viewModel: StreamViewModel) {
    var resolutions by remember { mutableStateOf(false) }
    OpeningTile("Resolution", sizeAndRate(config.resolution, config.bitrateKbps), open = resolutions) {
        resolutions = !resolutions
    }
    if (resolutions) {
        Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
            StreamResolution.entries.forEach { option ->
                OptionRow(
                    title = option.label,
                    note = sizeAndRate(option, option.recommendedBitrateKbps),
                    selected = option == config.resolution,
                    onClick = {
                        resolutions = false
                        if (option != config.resolution) viewModel.setResolution(option)
                    },
                )
            }
        }
    }
    Choice("Video format", StreamCodec.entries.map { it to it.label }, config.codec, viewModel::setCodec)
    Choice("Connection", STREAM_PATHS, config.transportMode, viewModel::setTransportMode)
}

@Composable
private fun <T> Choice(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    GroupTitle(title)
    val pick: (T) -> Unit = { if (it != selected) onSelect(it) }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth >= TabsMinWidth) {
            HelixTabs(
                labels = options.map { it.second },
                selectedIndex = options.indexOfFirst { it.first == selected },
                onSelect = { pick(options[it].first) },
            )
        } else {
            Column(modifier = Modifier.selectableGroup()) {
                options.forEach { (value, name) -> OptionRow(name, null, value == selected) { pick(value) } }
            }
        }
    }
}

/** Forgetting cannot be undone without the PIN on the PC, so it asks first, in the same place. */
@Composable
private fun PairingTile(host: String, ui: StreamViewportState, viewModel: StreamViewModel) {
    // A question nobody answered must not be waiting the next time the settings open.
    DisposableEffect(viewModel) { onDispose(viewModel::cancelForgetPairing) }
    val canForget = canForgetPairing(ui.streamState.status)
    // A stream that starts meanwhile takes the question away: the answer would end it.
    LaunchedEffect(canForget) { if (!canForget) viewModel.cancelForgetPairing() }
    if (ui.confirmingForgetPairing && canForget) {
        QuestionTile(
            question = "Forget $host?",
            detail = "To stream from it again you pair again, with a new PIN.",
            answer = "Forget",
            onAnswer = viewModel::confirmForgetPairing,
            onCancel = viewModel::cancelForgetPairing,
        )
        return
    }
    val forget: @Composable () -> Unit = {
        HelixButton("Forget", viewModel::requestForgetPairing, variant = HelixButtonVariant.Secondary)
    }
    SettingsTile(
        title = "Pairing with $host",
        note = if (canForget) {
            "Forget to pair again with a new PIN"
        } else {
            "It can be forgotten when the stream has ended"
        },
        button = forget.takeIf { canForget },
    )
}
