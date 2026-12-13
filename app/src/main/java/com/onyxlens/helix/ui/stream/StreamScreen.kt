package com.onyxlens.helix.ui.stream

import android.os.Build
import android.view.Surface as AndroidSurface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.onyxlens.helix.BuildConfig
import com.onyxlens.helix.R
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.StreamViewportState
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import com.onyxlens.helix.ui.theme.CockpitSurfaceBright
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixFormFactor
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.LocalHelixFormFactor
import com.onyxlens.helix.ui.theme.cardCorner
import com.onyxlens.helix.ui.theme.rememberReducedMotion

/** Scrim drawn over anything behind a card or sheet in the video well. */
private val WellScrim = Color.Black.copy(alpha = 0.72f)

/**
 * The video well. While no stream runs it holds the launch card; the settings sheet slides in from the right
 * (a bottom sheet when [settingsAsBottomSheet], i.e. on a phone).
 * [hostPicker] is the layout's host chip row, shown inside the launch card (null where the layout picks hosts elsewhere).
 * [controlsInHeader] is true where the layout's header / dock hosts the streaming controls (Keys, Clipboard,
 * Disconnect). Layouts without such a header (Tree, detached window, glasses) leave it false and get the same
 * controls in a slim bar above the video, never over it, so all four desktop corners stay clear.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StreamScreen(
    viewModel: StreamViewModel,
    modifier: Modifier = Modifier,
    hostPicker: (@Composable () -> Unit)? = null,
    controlsInHeader: Boolean = false,
    settingsAsBottomSheet: Boolean = false,
) {
    TrackRecomposition("StreamScreen")
    val uiState by viewModel.uiState.collectSliceWithLifecycle { it.toViewportState() }
    var showSettings by remember { mutableStateOf(false) }
    val streamState = uiState.streamState
    val status = streamState.status
    val isActivelyStreaming = isInAppStreaming(streamState)
    val formFactor = if (settingsAsBottomSheet) HelixFormFactor.Phone else LocalHelixFormFactor.current
    val reduced = rememberReducedMotion()
    val onOpenSettings = remember { { showSettings = true } }

    CompositionLocalProvider(LocalHelixFormFactor provides formFactor) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    // Phone in portrait: the video keeps its aspect ratio on top and the launch card sits below it.
    val cardBelow = streamHeroLayout(phone = settingsAsBottomSheet, landscape = maxWidth > maxHeight) ==
        StreamHeroLayout.VIDEO_ABOVE_CARD
    Column(modifier = Modifier.fillMaxSize()) {
    if (!controlsInHeader && isActivelyStreaming) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.weight(1f))
                StreamControls(viewModel = viewModel, compact = false)
            }
        }
    }
    // Stream Viewport; the launch card and settings sheet are laid over it, nothing is drawn over a running stream.
    val wellSize = if (cardBelow && !isActivelyStreaming) {
        Modifier.fillMaxWidth().aspectRatio(uiState.config.resolution.aspectRatio)
    } else {
        Modifier.weight(1f).fillMaxWidth()
    }
    BoxWithConstraints(
        modifier = wellSize.background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val targetAspect = uiState.config.resolution.aspectRatio
        val availableAspect = if (maxHeight > 0.dp) maxWidth / maxHeight else targetAspect
        val (surfaceWidth, surfaceHeight) = if (availableAspect > targetAspect) {
            (maxHeight * targetAspect) to maxHeight
        } else {
            maxWidth to (maxWidth / targetAspect)
        }

        val inputConnected = status == StreamConnectionStatus.Connected &&
            streamState.activeTransport.inApp
        // A SurfaceView punches a hole through the window. With no video in it, Android XR shows the
        // environment through that hole, so the view only exists while a session can render into it.
        val needsSurface = streamState.activeTransport != StreamTransportMode.EXTERNAL_NATIVE &&
            status in SURFACE_STATUSES
        var activeStreamSurface by remember { mutableStateOf<AndroidSurface?>(null) }
        val latestStreamFps by rememberUpdatedState(uiState.config.fps)
        LaunchedEffect(needsSurface, activeStreamSurface, uiState.config.fps) {
            if (!needsSurface) {
                activeStreamSurface = null
            } else {
                activeStreamSurface?.let { applyStreamSurfaceFrameRate(it, uiState.config.fps) }
            }
        }

        // Embedded SurfaceView Viewport sized to stream aspect ratio, with the touch/keyboard layer on top.
        // graphicsLayer isolates the stream surface + input layer into its own render layer.
        Box(
            modifier = Modifier
                .size(width = surfaceWidth, height = surfaceHeight)
                .graphicsLayer(),
        ) {
            if (needsSurface) AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        setTag(R.id.urxr_capture_surface_name, R.string.urxr_capture_moonlight_layer)
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                val surface = holder.surface
                                activeStreamSurface = surface
                                applyStreamSurfaceFrameRate(surface, latestStreamFps)
                                viewModel.attachSurface(surface)
                            }

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                if (activeStreamSurface === holder.surface) {
                                    activeStreamSurface = null
                                }
                                // Only detaches when this is the surface currently rendering the shared stream.
                                viewModel.detachSurface(holder.surface)
                            }
                        })
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (inputConnected) {
                StreamInputLayer(
                    onInput = viewModel::sendInput,
                    keyboardRequested = uiState.keyboardRequested,
                    modifier = Modifier.fillMaxSize(),
                )
                if (BuildConfig.DEBUG) {
                    StreamDebugTelemetryBadge(
                        streamUiStateFlow = viewModel.uiState,
                        modifier = Modifier.align(Alignment.TopStart),
                    )
                }
            }
        }

        // Launch / pairing / connect card while no in-app stream is running; it fades out when the stream starts.
        androidx.compose.animation.AnimatedVisibility(
            visible = !isActivelyStreaming && !cardBelow,
            enter = fadeIn(tween(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing)),
            exit = fadeOut(tween(HelixMotion.EMPHASIZED_MS, easing = HelixMotion.EmphasizedEasing)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(WellScrim),
                contentAlignment = Alignment.Center,
            ) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    StreamLaunchCard(
                        viewModel = viewModel,
                        uiState = uiState,
                        onOpenSettings = onOpenSettings,
                        hostPicker = hostPicker,
                        corner = formFactor.cardCorner(),
                    )
                }
            }
        }

        if (settingsAsBottomSheet) {
            if (showSettings) {
                ModalBottomSheet(
                    onDismissRequest = { showSettings = false },
                    sheetState = rememberBottomSheetState(
                        initialValue = SheetValue.Hidden,
                        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
                    ),
                    containerColor = MaterialTheme.colorScheme.surface,
                ) {
                    StreamSettingsSheet(
                        viewModel = viewModel,
                        uiState = uiState,
                        onDismiss = { showSettings = false },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            androidx.compose.animation.AnimatedVisibility(
                visible = showSettings,
                enter = fadeIn(tween(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing)),
                exit = fadeOut(tween(HelixMotion.EXIT_MS, easing = HelixMotion.ExitEasing)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(WellScrim)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { showSettings = false },
                        ),
                )
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = showSettings,
                modifier = Modifier.align(Alignment.CenterEnd),
                enter = if (reduced) {
                    fadeIn(tween(HelixMotion.FAST_MS))
                } else {
                    slideInHorizontally(tween(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing)) { it } +
                        fadeIn(tween(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing))
                },
                exit = if (reduced) {
                    fadeOut(tween(HelixMotion.FAST_MS))
                } else {
                    slideOutHorizontally(tween(HelixMotion.EXIT_MS, easing = HelixMotion.ExitEasing)) { it } +
                        fadeOut(tween(HelixMotion.EXIT_MS, easing = HelixMotion.ExitEasing))
                },
            ) {
                StreamSettingsSheet(
                    viewModel = viewModel,
                    uiState = uiState,
                    onDismiss = { showSettings = false },
                    modifier = Modifier.fillMaxHeight().widthIn(max = 560.dp).fillMaxWidth(),
                )
            }
        }
    }
    if (cardBelow) {
        androidx.compose.animation.AnimatedVisibility(
            visible = !isActivelyStreaming,
            modifier = Modifier.weight(1f),
            enter = fadeIn(tween(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing)),
            exit = fadeOut(tween(HelixMotion.EXIT_MS, easing = HelixMotion.ExitEasing)),
        ) {
            Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                StreamLaunchCard(
                    viewModel = viewModel,
                    uiState = uiState,
                    onOpenSettings = onOpenSettings,
                    hostPicker = hostPicker,
                    corner = formFactor.cardCorner(),
                )
            }
        }
    }
    }
    }

    if (uiState.confirmingForgetPairing) {
        ForgetPairingDialog(
            host = uiState.hostName,
            onConfirm = viewModel::confirmForgetPairing,
            onDismiss = viewModel::cancelForgetPairing,
        )
    }
    }
}

/** Debug-only telemetry badge isolated into its own leaf so stats ticks never recompose [StreamScreen]. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun StreamDebugTelemetryBadge(
    streamUiStateFlow: StateFlow<StreamUiState>,
    modifier: Modifier = Modifier,
) {
    val stats: StreamTelemetry by streamUiStateFlow.collectSliceWithLifecycle { it.telemetry }
    stats.outputDrops?.let { output ->
        Text(
            text = "Drops ${stats.droppedFrames} · Output $output · Rendered ${stats.renderedFrames}" +
                " · Network missing ${stats.networkMissingFrames}",
            modifier = modifier
                .background(Color.Black.copy(alpha = 0.75f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Forget pairing is destructive and unrecoverable without the host PIN, so it only runs from this dialog. */
@Composable
private fun ForgetPairingDialog(host: String?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CockpitSurfaceBright,
        title = { Text("Forget pairing with ${host ?: "this host"}?") },
        text = { Text("Starting a stream will ask for a new PIN on the host.") },
        confirmButton = {
            HelixButton(label = "Forget pairing", onClick = onConfirm, variant = HelixButtonVariant.DestructiveConfirm)
        },
        dismissButton = {
            HelixButton(label = "Cancel", onClick = onDismiss, variant = HelixButtonVariant.Tertiary)
        },
    )
}

/** Session states in which a decoder may render, so the video SurfaceView must exist. */
private val SURFACE_STATUSES = setOf(
    StreamConnectionStatus.Connecting,
    StreamConnectionStatus.Connected,
    StreamConnectionStatus.Reconnecting,
)

/** Returns the target frame rate for [Surface.setFrameRate], or `null` when [fps] is invalid. */
internal fun streamSurfaceFrameRateTarget(fps: Int): Float? =
    fps.takeIf { it > 0 }?.toFloat()

/**
 * Hints SurfaceFlinger with the Moonlight stream's real fps so display pacing matches
 * [com.onyxlens.helix.stream.MoonlightNativeBridge] / `VideoOutputPacer` without forcing a heavy mode switch.
 */
internal fun applyStreamSurfaceFrameRate(surface: AndroidSurface, fps: Int) {
    val targetFps = streamSurfaceFrameRateTarget(fps) ?: return
    if (!surface.isValid) return
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            surface.setFrameRate(
                targetFps,
                AndroidSurface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                AndroidSurface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS,
            )
        } else {
            surface.setFrameRate(
                targetFps,
                AndroidSurface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
            )
        }
    }
}
