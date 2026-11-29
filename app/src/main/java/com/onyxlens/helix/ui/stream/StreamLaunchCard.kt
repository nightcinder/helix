@file:OptIn(ExperimentalLayoutApi::class)

package com.onyxlens.helix.ui.stream

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Launch
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.ui.state.AppListStatus
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixFilterChip
import com.onyxlens.helix.ui.theme.HelixFormFactor
import com.onyxlens.helix.ui.theme.LocalHelixFormFactor

/** 40sp monospace with tabular figures: the pairing PIN is the largest text in the app. */
private val PinStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Bold,
    fontSize = 40.sp,
    lineHeight = 48.sp,
    fontFeatureSettings = "tnum",
)

/**
 * The one card in the video well while no stream is running: pick a host and app, start, or read what went wrong.
 * [hostPicker] is the layout's own host chip row (null where the layout picks hosts elsewhere).
 */
@Composable
internal fun StreamLaunchCard(
    viewModel: StreamViewModel,
    uiState: StreamUiState,
    onOpenSettings: () -> Unit,
    hostPicker: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    /** Card radius: 16 on XR, 12 on a phone (DESIGN.md Cards). */
    corner: Dp = CornerLarge,
) {
    val state = uiState.streamState
    val cardPadding = if (LocalHelixFormFactor.current == HelixFormFactor.Phone) 16.dp else 24.dp
    val status = state.status
    val picker = uiState.appPicker
    val copy = streamHeroCopy(
        status = status,
        host = uiState.hostName,
        app = uiState.config.appTitle,
        stage = state.stage,
        error = state.errorMessage,
        reauthenticating = state.isReauthenticating,
        needsPairing = picker.status == AppListStatus.Unpaired,
    )
    val isError = status == StreamConnectionStatus.Error
    val noApps = picker.status == AppListStatus.Loaded && picker.apps.isEmpty()
    // Enter starts the stream whenever the card offers a primary action (same condition LaunchActions uses).
    val enterStarts = copy.primaryLabel != null && !(noApps && uiState.hostName != null)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(enterStarts) {
        if (enterStarts) runCatching { focusRequester.requestFocus() }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(corner),
        modifier = modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .onKeyEvent { event ->
                val isEnter = event.key == Key.Enter || event.key == Key.NumPadEnter
                if (enterStarts && isEnter && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                    viewModel.connect()
                    true
                } else {
                    false
                }
            }
            .focusRequester(focusRequester)
            .focusable(),
    ) {
        when {
            // The Start button stays put and turns pending, so the card does not jump while the stream negotiates.
            status == StreamConnectionStatus.Connecting -> Column(
                modifier = Modifier.padding(cardPadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CardHeading(title = copy.title, detail = null, isError = false)
                HelixButton(
                    label = if (picker.status == AppListStatus.Unpaired) "Pair and start" else "Start stream",
                    onClick = viewModel::connect,
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Default.PlayArrow,
                    pending = true,
                )
                HelixButton(label = "Cancel", onClick = viewModel::disconnect, variant = HelixButtonVariant.Secondary)
            }
            status == StreamConnectionStatus.Reconnecting ->
                ProgressLine(copy.title, onCancel = viewModel::disconnect)
            status == StreamConnectionStatus.DataExpired && state.isReauthenticating ->
                ProgressLine(copy.title, onCancel = null)
            status == StreamConnectionStatus.Pairing -> Column(
                modifier = Modifier.padding(cardPadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(copy.title, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = state.pairingPin.orEmpty().toCharArray().joinToString(" "),
                    style = PinStyle,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                HelixButton(label = "Cancel", onClick = viewModel::cancelPairing, variant = HelixButtonVariant.Secondary)
            }
            else -> Column(
                modifier = Modifier.padding(cardPadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CardHeading(title = copy.title, detail = copy.detail, isError = isError)
                if (status == StreamConnectionStatus.Connected) {
                    HelixButton(
                        label = "Disconnect",
                        onClick = viewModel::disconnect,
                        variant = HelixButtonVariant.Secondary,
                        icon = Icons.Default.Stop,
                    )
                    OpenInArtemis(viewModel)
                } else {
                    val canPick = status != StreamConnectionStatus.DataExpired
                    if (canPick) hostPicker?.invoke()
                    if (canPick && uiState.hostName != null) AppSection(viewModel, uiState)
                    LaunchActions(viewModel, uiState, copy, onOpenSettings)
                }
            }
        }
    }
}

@Composable
private fun CardHeading(title: String, detail: String?, isError: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isError) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = "Error",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
        if (detail != null) {
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Connecting, reconnecting and re-authenticating collapse the card to one 56dp line. */
@Composable
private fun ProgressLine(text: String, onCancel: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = if (onCancel != null) 8.dp else 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 2)
        if (onCancel != null) {
            HelixButton(label = "Cancel", onClick = onCancel, variant = HelixButtonVariant.Secondary)
        }
    }
}

/** App dropdown with refresh, the resume / replace choice when another app runs, and the app-list problem line. */
@Composable
private fun AppSection(viewModel: StreamViewModel, uiState: StreamUiState) {
    val picker = uiState.appPicker
    val config = uiState.config
    val catalog = picker.catalog
    val running = catalog?.runningApp
    val otherAppRunning = catalog != null && catalog.currentGame != 0 && catalog.currentGame != config.appId
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StreamDropdown(
                label = "App",
                value = config.appTitle,
                options = picker.apps,
                onSelect = viewModel::selectApp,
                enabled = picker.apps.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) { app ->
                Text(if (app.id == catalog?.currentGame) "${app.title} (running)" else app.title)
            }
            IconButton(
                onClick = viewModel::refreshApps,
                enabled = picker.status != AppListStatus.Loading,
                modifier = Modifier.size(48.dp),
            ) {
                if (picker.status == AppListStatus.Loading) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh apps")
                }
            }
        }
        if (otherAppRunning && running != null) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HelixFilterChip(
                    selected = false,
                    onClick = { viewModel.selectApp(running) },
                    label = { Text("Resume ${running.title}") },
                )
                HelixFilterChip(
                    selected = config.replaceRunningApp,
                    onClick = { viewModel.setReplaceRunningApp(!config.replaceRunningApp) },
                    label = { Text("Replace and launch") },
                )
            }
        }
        if (picker.status == AppListStatus.Error) {
            Text(
                "App list unavailable: ${picker.message}. Streaming ${config.appTitle}.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** Primary action plus settings; a host with no apps gets the empty state instead of a Start button. */
@Composable
private fun LaunchActions(
    viewModel: StreamViewModel,
    uiState: StreamUiState,
    copy: StreamHeroCopy,
    onOpenSettings: () -> Unit,
) {
    val picker = uiState.appPicker
    val status = uiState.streamState.status
    val noApps = picker.status == AppListStatus.Loaded && picker.apps.isEmpty()
    val ready = status == StreamConnectionStatus.Disconnected || status == StreamConnectionStatus.NotPaired
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (noApps && uiState.hostName != null) {
            Text("Host returned no apps", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HelixButton(label = "Retry", onClick = viewModel::refreshApps, variant = HelixButtonVariant.Secondary)
        } else if (copy.primaryLabel != null) {
            HelixButton(
                label = copy.primaryLabel,
                onClick = viewModel::connect,
                modifier = Modifier.fillMaxWidth(),
                icon = if (ready) Icons.Default.PlayArrow else null,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (uiState.hostName != null) {
                HelixButton(
                    label = "Stream settings",
                    onClick = onOpenSettings,
                    variant = if (ready) HelixButtonVariant.Secondary else HelixButtonVariant.Tertiary,
                    icon = Icons.Default.Settings,
                )
            }
            OpenInArtemis(viewModel)
        }
    }
}

/** Hands the session to the standalone Moonlight / Artemis app. */
@Composable
private fun OpenInArtemis(viewModel: StreamViewModel) {
    val context = LocalContext.current
    HelixButton(
        label = "Open in Artemis",
        onClick = { context.startActivity(viewModel.launchNativeMoonlight(context)) },
        variant = HelixButtonVariant.Tertiary,
        icon = Icons.AutoMirrored.Filled.Launch,
    )
}
