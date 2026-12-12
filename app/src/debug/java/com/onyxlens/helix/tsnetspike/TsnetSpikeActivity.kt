@file:Suppress("FunctionNaming") // Compose UI functions use PascalCase.

package com.onyxlens.helix.tsnetspike

import android.os.Bundle
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.onyxlens.helix.R
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixTheme
import java.util.Locale

private const val VIDEO_ASPECT_RATIO = 16f / 9f

class TsnetSpikeActivity : ComponentActivity() {
    private val session by viewModels<TsnetSpikeSession>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            HelixTheme {
                val state by session.state.collectAsStateWithLifecycle()
                SpikeScreen(state, session)
            }
        }
    }
}

@Composable
private fun SpikeScreen(state: SpikeUi, session: TsnetSpikeSession) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.tsnet_spike_label),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text("Tailnet: ${state.nodeState}", color = MaterialTheme.colorScheme.onSurface)
        if (state.loginUrl.isNotEmpty()) LoginLink(state.loginUrl, session::browserUnavailable)
        SpikeVideo(state, session::attachSurface)
        if (state.stage.isNotEmpty()) {
            Text(state.stage, color = MaterialTheme.colorScheme.onSurface)
        }
        state.pin?.let { pin ->
            SelectionContainer {
                Text(
                    pin,
                    style = MaterialTheme.typography.displaySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.active) {
            HelixButton("Stop stream", session::stopStream, size = HelixButtonSize.Medium)
        } else {
            HelixButton(
                "Start stream",
                session::startStream,
                size = HelixButtonSize.Medium,
                enabled = state.ready && state.surfaceReady,
            )
        }
        if (state.ports.isNotEmpty()) {
            Text(
                state.ports.entries.joinToString("  /  ") { (name, port) -> "$name $port" },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LoginLink(url: String, onError: () -> Unit) {
    val handler = LocalUriHandler.current
    HelixButton(
        label = url,
        onClick = {
            try {
                require(url.startsWith("https://"))
                handler.openUri(url)
            } catch (_: IllegalArgumentException) {
                onError()
            }
        },
        modifier = Modifier.fillMaxWidth(),
        variant = HelixButtonVariant.Tertiary,
        size = HelixButtonSize.Medium,
    )
}

@Composable
private fun SpikeVideo(state: SpikeUi, onSurface: (Surface?) -> Unit) {
    Box(Modifier.fillMaxWidth().aspectRatio(VIDEO_ASPECT_RATIO).background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                SurfaceView(context).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) = onSurface(holder.surface)
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                        override fun surfaceDestroyed(holder: SurfaceHolder) = onSurface(null)
                    })
                }
            },
        )
        if (state.stats != null) {
            Text(
                text = statsLabel(state),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(8.dp),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

private fun statsLabel(state: SpikeUi): String {
    val stats = state.stats ?: return ""
    return buildList {
        if (stats.fps > 0) add(String.format(Locale.ROOT, "%.1f fps", stats.fps))
        if (stats.rttMs > 0) add("RTT ${stats.rttMs} ms")
        stats.decoderTimeMs?.let { add(String.format(Locale.ROOT, "Decode %.1f ms", it)) }
        state.cpuPercent?.let { add("CPU $it%") }
    }.joinToString("  ·  ") + "\n" + videoStatsLabel(state, stats.droppedFrames, stats.activeCodec.wireName)
}

private fun videoStatsLabel(state: SpikeUi, drops: Long, codec: String): String {
    val video = state.videoStats
    val hardware = when (state.decoderHardware) {
        true -> "yes"
        false -> "no"
        null -> "unknown"
    }
    val decoder = "$codec · ${video?.decoderName ?: "Decoder unavailable"} · HW $hardware"
    val counts = if (video == null) "Drops $drops" else {
        "Drops ${video.droppedFrames} (output ${video.outputDrops}) · Rendered ${video.renderedFrames}\n" +
            "Network missing ${video.networkMissingFrames}"
    }
    return "$decoder\n$counts"
}
