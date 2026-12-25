package com.onyxlens.helix.ui.stream

import android.os.Build
import android.view.Surface as AndroidSurface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import com.onyxlens.helix.BuildConfig
import com.onyxlens.helix.R
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.ui.panels.LocalNetworkLocation
import com.onyxlens.helix.ui.panels.NetworkLocation
import com.onyxlens.helix.ui.parts.PanelPage
import com.onyxlens.helix.ui.parts.PanelPages
import com.onyxlens.helix.ui.state.StreamUiState
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.StreamViewportState
import com.onyxlens.helix.ui.state.TrackRecomposition
import com.onyxlens.helix.ui.state.WakeState
import com.onyxlens.helix.ui.state.collectSliceWithLifecycle
import com.onyxlens.helix.ui.theme.HelixFormFactor
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.LocalHelixFormFactor
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** How long a route waits for the first answer to "is the device at home". Without one it counts as away. */
private const val LOCATION_WAIT_MS = 2_000L

/**
 * The stream. While no picture runs, the launch screen covers the black area; the stream settings are a page over it.
 * [launchHosts] gives the PCs and how they are right now, see [rememberLaunchHosts]. It is only called while the launch
 * screen shows. There is no default: without it the screen would say things about a PC that are long past.
 * [controlsInHeader] is true where the layout's header / dock hosts the streaming controls (Keys, Clipboard,
 * Disconnect). Layouts without such a header (Tree, detached window, glasses) leave it false and get the same
 * controls in a slim bar above the video, never over it, so all four desktop corners stay clear.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun StreamScreen(
    viewModel: StreamViewModel,
    launchHosts: @Composable () -> LaunchHosts,
    modifier: Modifier = Modifier,
    controlsInHeader: Boolean = false,
    phone: Boolean = false,
) {
    TrackRecomposition("StreamScreen")
    val uiState by viewModel.uiState.collectSliceWithLifecycle { it.toViewportState() }
    // The picture of another PC is not shown in the place of this one.
    val elsewhere = anotherPcStreams(uiState)
    val streaming = isInAppStreaming(uiState.streamState) && !elsewhere
    KeepScreenOn(isStreamUnderWay(uiState.streamState) || uiState.wake is WakeState.Waiting)
    TellWhetherAtHome(viewModel)
    val focus = rememberStreamFocus()
    SideEffect { focus.streamIs(uiState.streamState) }

    val formFactor = if (phone) HelixFormFactor.Phone else LocalHelixFormFactor.current
    CompositionLocalProvider(LocalHelixFormFactor provides formFactor) {
        Column(modifier = modifier.fillMaxSize().then(focus.area)) {
            if (!controlsInHeader && streaming) SlimControlBar(viewModel)
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().background(Color.Black).then(focus.content),
                contentAlignment = Alignment.Center,
            ) {
                if (!elsewhere) VideoWell(viewModel, uiState, focus)
                // It fades out over the first picture, so the area is never empty in between.
                // The full name, because the Column around it has one of its own.
                androidx.compose.animation.AnimatedVisibility(
                    visible = !streaming,
                    enter = fadeIn(tween(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing)),
                    exit = fadeOut(tween(HelixMotion.EMPHASIZED_MS, easing = HelixMotion.EmphasizedEasing)),
                ) {
                    BeforeTheStream(viewModel, uiState, launchHosts, focus)
                }
            }
        }
    }
}

/** The screen stays on from the first press on Start until the stream ends, also while it connects or comes back. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/** The client asks for every route, so it gets the live answer and not the one of this moment. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun TellWhetherAtHome(viewModel: StreamViewModel) {
    val location = LocalNetworkLocation.current ?: return
    LaunchedEffect(viewModel, location) {
        viewModel.setAtHomeCheck {
            withTimeoutOrNull(LOCATION_WAIT_MS) { location.first { it != NetworkLocation.CHECKING } } ==
                NetworkLocation.LAN
        }
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun SlimControlBar(viewModel: StreamViewModel) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            StreamControls(viewModel = viewModel, compact = false)
        }
    }
}

/** The launch screen, and the settings as a page over it. Nothing here opens a window. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun BeforeTheStream(
    viewModel: StreamViewModel,
    uiState: StreamViewportState,
    launchHosts: @Composable () -> LaunchHosts,
    focus: StreamFocus,
) {
    // Also gone when Helix is in the background: the screen stays composed then.
    LifecycleStartEffect(viewModel) {
        viewModel.onLaunchScreen(shown = true)
        onStopOrDispose { viewModel.onLaunchScreen(shown = false) }
    }
    var settings by remember { mutableStateOf(false) }
    val location = LocalNetworkLocation.current?.collectSliceWithLifecycle { it }?.value
    PanelPages(
        page = if (settings) Unit else null,
        sameWhen = { it },
        pageContent = {
            PanelPage(title = "Stream settings", onBack = { settings = false }) {
                StreamSettingsSheet(viewModel, uiState, Modifier.fillMaxSize())
            }
        },
    ) {
        LaunchScreen(
            viewModel = viewModel,
            uiState = uiState,
            hosts = launchHosts(),
            away = location == NetworkLocation.WAN,
            onOpenSettings = { settings = true },
            focus = focus,
        )
    }
}

/** The video at the shape of the stream, with the touch and keyboard layer on top. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun VideoWell(viewModel: StreamViewModel, uiState: StreamViewportState, focus: StreamFocus) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val inUse = uiState.streamState.settingsInUse(uiState.config)
        val aspect = inUse.resolution.aspectRatio
        val wide = maxHeight > 0.dp && maxWidth / maxHeight > aspect
        val width = if (wide) maxHeight * aspect else maxWidth
        val height = if (wide) maxHeight else maxWidth / aspect
        // graphicsLayer isolates the stream surface + input layer into its own render layer.
        Box(modifier = Modifier.size(width = width, height = height).graphicsLayer()) {
            // A SurfaceView punches a hole through the window. With no video in it, Android XR shows the
            // environment through that hole, so the view only exists while a session can render into it.
            if (uiState.streamState.status in SURFACE_STATUSES) StreamSurface(viewModel, inUse.fps)
            if (isInAppStreaming(uiState.streamState)) {
                StreamInputLayer(
                    onInput = viewModel::sendInput,
                    keyboardRequested = uiState.keyboardRequested,
                    mayTakeFocus = focus::mayTakeFocus,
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
    }
}

@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
private fun StreamSurface(viewModel: StreamViewModel, fps: Int) {
    var active by remember { mutableStateOf<AndroidSurface?>(null) }
    val latestFps by rememberUpdatedState(fps)
    LaunchedEffect(active, fps) { active?.let { applyStreamSurfaceFrameRate(it, fps) } }
    AndroidView(
        factory = { ctx ->
            SurfaceView(ctx).apply {
                setTag(R.id.urxr_capture_surface_name, R.string.urxr_capture_moonlight_layer)
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        val surface = holder.surface
                        active = surface
                        applyStreamSurfaceFrameRate(surface, latestFps)
                        viewModel.attachSurface(surface)
                    }

                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        if (active === holder.surface) active = null
                        // Only detaches when this is the surface currently rendering the shared stream.
                        viewModel.detachSurface(holder.surface)
                    }
                })
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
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
