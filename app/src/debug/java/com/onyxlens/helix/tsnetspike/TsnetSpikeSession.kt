package com.onyxlens.helix.tsnetspike

import android.app.Application
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.onyxlens.helix.BuildConfig
import com.onyxlens.helix.core.model.StreamTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

internal data class SpikeUi(
    val nodeState: String = "Starting",
    val loginUrl: String = "",
    val ready: Boolean = false,
    val active: Boolean = false,
    val stage: String = "",
    val pin: String? = null,
    val error: String? = null,
    val surfaceReady: Boolean = false,
    val ports: Map<String, Int> = emptyMap(),
    val stats: StreamTelemetry? = null,
    val videoStats: SpikeVideoStats? = null,
    val decoderHardware: Boolean? = null,
    val cpuPercent: Int? = null,
)

internal class TsnetSpikeSession(app: Application) : AndroidViewModel(app) {
    private val ui = MutableStateFlow(SpikeUi())
    val state = ui.asStateFlow()

    private val nativeStream = TsnetSpikeStream(ui)

    private var forwards: SpikeForwards? = null
    private var surface: Surface? = null
    private var stream: Job? = null

    init {
        viewModelScope.launch {
            nodeOwner.withLock { runNode(app) }
        }
    }

    private suspend fun runNode(app: Application) {
        val host = BuildConfig.HELIX_TAILNET_STREAM_HOST
        if (host.isBlank()) {
            ui.update {
                it.copy(
                    nodeState = "Stopped",
                    error = "Build the debug APK with the tsnet AAR and HELIX_TAILNET_STREAM_HOST.",
                )
            }
            return
        }

        var binding: TsnetBinding? = null
        try {
            val api = withContext(Dispatchers.IO) { TsnetBinding.load() }
            binding = api
            val routes = SpikeForwards(api, host)
            forwards = routes
            withContext(Dispatchers.IO) {
                api.start(app.filesDir.resolve("tsnet-spike").path, "helix-android-spike")
            }
            monitorNode(api, routes)
        } catch (failure: IOException) {
            ui.update {
                it.copy(nodeState = "Stopped", ready = false, error = failure.message ?: "tsnet setup failed.")
            }
        } finally {
            withContext(NonCancellable) {
                stream?.cancelAndJoin()
                withContext(Dispatchers.IO) { binding?.stop() }
                forwards = null
            }
        }
    }

    private suspend fun monitorNode(binding: TsnetBinding, routes: SpikeForwards) {
        while (true) {
            val (nodeState, url) = withContext(Dispatchers.IO) {
                val status = binding.state()
                if (status == "Running") routes.bindPairingPorts()
                status to if (status == "NeedsLogin") binding.loginUrl() else ""
            }
            if (nodeState != "Running") stream?.cancel()
            ui.update { it.copy(nodeState = nodeState, ready = nodeState == "Running", loginUrl = url) }
            delay(POLL_INTERVAL_MS)
        }
    }

    fun attachSurface(newSurface: Surface?) {
        surface = newSurface
        ui.update { it.copy(surfaceReady = newSurface != null) }
        // Stop when leaving the video surface. Browser sign-in keeps the tsnet node alive.
        if (newSurface == null) stopStream()
    }

    fun startStream() {
        val routes = forwards ?: return
        val window = surface ?: return
        if (ui.value.ready && stream?.isCompleted != false) {
            stream = viewModelScope.launch { nativeStream.run(routes, window) }
        }
    }

    fun stopStream() {
        stream?.cancel()
    }

    fun browserUnavailable() {
        ui.update { it.copy(error = "No browser could open the Tailscale sign-in link.") }
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1000L
        val nodeOwner = Mutex()
    }
}
