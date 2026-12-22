package com.onyxlens.helix.stream

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.Surface
import com.onyxlens.helix.core.model.AppDiscovery
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.stream.MoonlightStreamClient
import com.onyxlens.helix.stream.nv.NvCrypto
import com.onyxlens.helix.stream.nv.NvGateway
import com.onyxlens.helix.stream.nv.NvIdentityStore
import com.onyxlens.helix.stream.nv.NvLaunch
import com.onyxlens.helix.stream.nv.PairResult
import com.onyxlens.helix.stream.nv.PairingCheck
import com.onyxlens.helix.tailnet.LOOPBACK
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** Runs Moonlight natively over direct sockets or the embedded Tailscale node. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DualPathMoonlightClient(
    private val nativeBridge: MoonlightNativeBridge,
    private val routes: StreamRoutes,
    private val identityStore: NvIdentityStore,
    // All blocking JNI calls (start/stop) run on this single-thread dispatcher so they never block the main thread.
    private val nativeDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    private val clientScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val pinGenerator: () -> String = NvCrypto::generatePin,
    private val nativeAvailable: () -> Boolean = { MoonlightNativeBridge.isLibraryLoaded },
) : MoonlightStreamClient {

    companion object {
        const val MOONLIGHT_PACKAGE = "com.limelight"
        const val ARTEMIS_PACKAGE = "com.limelight.noir"

        private const val MAX_PORT = 65535
        private const val DIRECT_PROBE_TIMEOUT_MS = 1_000

        const val NATIVE_UNAVAILABLE_MESSAGE = "Native streaming engine is not available in this build"
        suspend fun probeHostReachable(hostIp: String, port: Int): Boolean = withContext(Dispatchers.IO) {
            try {
                port in 1..MAX_PORT && hostIp.isNotBlank() && Socket().use {
                    it.connect(InetSocketAddress(hostIp, port), DIRECT_PROBE_TIMEOUT_MS)
                    true
                }
            } catch (_: IOException) {
                false
            }
        }
    }

    private var currentConfig = StreamConfig()

    private val surfaceLock = Any()

    @Volatile
    private var attachedSurface: Surface? = null
    private var pollJob: Job? = null
    private var connectJob: Job? = null
    private val operations = Mutex()

    // Mutated on nativeDispatcher. JNI invokes bind synchronously before a negotiated port is used.
    private var mediaForwards: StreamForwards? = null

    /** Identifies the live native session; events carrying an older id are ignored. */
    @Volatile
    private var nativeSessionId = 0

    /** Guarded by surfaceLock. Surface changes reach JNI only after native start returns. */
    private var nativeSessionActive = false

    private val _state = MutableStateFlow(StreamConnectionState())
    override val state: StateFlow<StreamConnectionState> = _state.asStateFlow()

    private val _telemetry = MutableStateFlow(StreamTelemetry())
    override val telemetry: StateFlow<StreamTelemetry> = _telemetry.asStateFlow()

    override suspend fun connect(config: StreamConfig) = operations.withLock {
        disconnectLocked()
        currentConfig = config
        _state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connecting,
            targetHostIp = config.hostIp,
            stage = "Checking network",
        )
        connectJob = clientScope.launch { connectOnRoute(config) }
    }

    private suspend fun connectOnRoute(config: StreamConfig) {
        val mode = routes.resolve(config)
        _state.update { it.copy(activeTransport = mode) }
        if (mode == StreamTransportMode.EXTERNAL_NATIVE) {
            _state.update {
                it.copy(status = StreamConnectionStatus.Connected, connectedEpochMs = System.currentTimeMillis())
            }
        } else {
            connectNative(config, mode)
        }
    }

    private suspend fun connectNative(config: StreamConfig, mode: StreamTransportMode) {
        try {
            if (mode == StreamTransportMode.TAILNET) setStage("Connecting to Tailscale")
            val gateway = routes.gateway(mode, config.hostIp)
            if (!nativeAvailable()) {
                failStream(NATIVE_UNAVAILABLE_MESSAGE)
                return
            }

            val host = config.hostIp
            setStage("Checking pairing")
            if (gateway.checkPairing(host) is PairingCheck.NotPaired && !runPairing(gateway, host)) return

            setStage("Launching session on host")
            val launch = gateway.launch(host, config, nativeBridge.launchQueryParameters())
            setStage("Starting stream")
            startNative(config, launch, mode)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            failStream(e.message ?: "Could not reach the host")
        } catch (e: IllegalArgumentException) {
            failStream(e.message ?: "Stream setup failed")
        }
    }

    /** Runs PIN pairing. Returns true when paired; otherwise the UI state already reflects why not. */
    private suspend fun runPairing(gateway: NvGateway, host: String): Boolean {
        val pin = pinGenerator()
        _state.update {
            it.copy(
                status = StreamConnectionStatus.Pairing,
                pairingPin = pin,
                stage = null,
                errorMessage = null,
            )
        }
        val result = try {
            gateway.pair(host, pin)
        } catch (ce: CancellationException) {
            // The owner cancelled (or disconnect was pressed): fall back to NotPaired, not an error.
            _state.update {
                if (it.status == StreamConnectionStatus.Pairing) {
                    it.copy(status = StreamConnectionStatus.NotPaired, pairingPin = null)
                } else {
                    it
                }
            }
            throw ce
        } catch (e: IOException) {
            PairResult.Failed(e.message ?: "Could not reach the host")
        }
        return when (result) {
            is PairResult.Paired -> {
                _state.update {
                    it.copy(status = StreamConnectionStatus.Connecting, pairingPin = null, stage = "Paired")
                }
                true
            }
            PairResult.PinWrong -> {
                failStream("The host rejected the PIN. Tap Start Stream to try again.")
                false
            }
            PairResult.AlreadyInProgress -> {
                failStream("Another pairing is already in progress on the host. Wait a minute, then try again.")
                false
            }
            is PairResult.Failed -> {
                failStream("Pairing failed: ${result.reason}")
                false
            }
        }
    }

    private suspend fun startNative(config: StreamConfig, launch: NvLaunch, mode: StreamTransportMode) {
        withContext(nativeDispatcher) {
            val forwards = routes.mediaForwards(mode)
            mediaForwards = forwards
            try {
                startNativeOnDispatcher(config, launch, forwards)
            } catch (e: IOException) {
                stopNative()
                throw e
            }
        }
    }

    private fun startNativeOnDispatcher(config: StreamConfig, launch: NvLaunch, forwards: StreamForwards?) {
        val sessionId = ++nativeSessionId
        val params = NativeStartParams(
            host = if (forwards == null) launch.host else LOOPBACK,
            appVersion = launch.appVersion,
            gfeVersion = launch.gfeVersion,
            rtspSessionUrl = forwards?.forwardRtsp(launch.rtspSessionUrl) ?: launch.rtspSessionUrl,
            serverCodecModeSupport = launch.serverCodecModeSupport,
            width = config.width,
            height = config.height,
            fps = config.fps,
            bitrateKbps = config.bitrateKbps,
            supportedVideoFormats = MoonlightNativeBridge.supportedVideoFormats(config.codec),
            riKey = launch.riKey,
            riKeyId = launch.riKeyId,
            smallRemotePackets = forwards != null,
        )
        nativeBridge.listener = { event -> if (sessionId == nativeSessionId) onNativeEvent(sessionId, event) }
        nativeBridge.negotiatedUdpPortListener = forwards?.let { relays ->
            { _: String, port: Int ->
                try {
                    relays.bind("udp", port)
                    true
                } catch (e: IOException) {
                    failStream(e.message ?: "Could not forward a Moonlight media port.")
                    stopNativeInBackground(sessionId)
                    false
                }
            }
        }
        // Native start clears the previous window. Publish the current surface after that reset.
        val accepted = nativeBridge.start(params, null)
        synchronized(surfaceLock) {
            if (accepted && sessionId == nativeSessionId) {
                nativeSessionActive = true
                attachedSurface?.let { nativeBridge.setSurface(it) }
            }
        }
        if (!accepted) {
            stopNative()
            failStream("Could not start the native stream engine")
        }
    }

    private fun onNativeEvent(sessionId: Int, event: NativeStreamEvent) {
        if (_state.value.status == StreamConnectionStatus.Error) return
        when (event) {
            is NativeStreamEvent.StageStarting -> {
                _state.update {
                    if (it.status == StreamConnectionStatus.Connecting) it.copy(stage = prettyStage(event.name)) else it
                }
            }
            is NativeStreamEvent.StageComplete -> Unit
            is NativeStreamEvent.StageFailed -> {
                failStream("Stream failed during ${event.name} (error ${event.errorCode})")
                stopNativeInBackground(sessionId)
            }
            NativeStreamEvent.ConnectionStarted -> {
                _state.update {
                    it.copy(
                        status = StreamConnectionStatus.Connected,
                        errorMessage = null,
                        connectedEpochMs = System.currentTimeMillis(),
                        stage = null,
                        pairingPin = null,
                    )
                }
                startStatsPolling(sessionId)
            }
            is NativeStreamEvent.StartResult -> {
                if (event.result != 0) {
                    failStream("Could not start the stream (error ${event.result})")
                    stopNativeInBackground(sessionId)
                }
            }
            is NativeStreamEvent.ConnectionTerminated -> {
                if (event.errorCode == 0) {
                    _state.update {
                        it.copy(
                            status = StreamConnectionStatus.Disconnected,
                            activeTransport = StreamTransportMode.AUTO,
                            errorMessage = "The host ended the stream",
                            connectedEpochMs = null,
                            stage = null,
                        )
                    }
                } else {
                    failStream("Connection lost (error ${event.errorCode})")
                }
                _telemetry.value = StreamTelemetry()
                stopNativeInBackground(sessionId)
            }
            is NativeStreamEvent.ConnectionStatus -> Unit
        }
    }

    /** LiStopConnection must not run on the callback thread that reported the failure. */
    private fun stopNativeInBackground(sessionId: Int) {
        if (sessionId != nativeSessionId) return
        pollJob?.cancel()
        pollJob = null
        clientScope.launch(nativeDispatcher) {
            if (sessionId == nativeSessionId) stopNative()
        }
    }

    private fun failStream(message: String) {
        _state.update {
            it.copy(
                status = StreamConnectionStatus.Error,
                errorMessage = message,
                connectedEpochMs = null,
                pairingPin = null,
                stage = null,
            )
        }
    }

    private fun setStage(stage: String) {
        _state.update { if (it.status == StreamConnectionStatus.Connecting) it.copy(stage = stage) else it }
    }

    private fun prettyStage(name: String): String =
        name.replaceFirstChar { c -> c.uppercaseChar() }

    override fun cancelPairing() {
        if (_state.value.status == StreamConnectionStatus.Pairing) {
            connectJob?.cancel()
        }
    }

    override suspend fun forgetPairing() = operations.withLock {
        val config = currentConfig
        disconnectLocked()
        identityStore.clearPairing(config.hostIp)
        _state.update { it.copy(status = StreamConnectionStatus.NotPaired) }

        try {
            routes.gateway(routes.resolve(config), config.hostIp).unpair(config.hostIp)
        } catch (_: IOException) {
            // The local pin is already gone if route setup or the host request fails.
        }
    }

    private fun startStatsPolling(sessionId: Int) {
        pollJob?.cancel()
        pollJob = clientScope.launch {
            while (isActive && sessionId == nativeSessionId && _state.value.status == StreamConnectionStatus.Connected) {
                // Only measured data: with no native data the telemetry stays zero.
                val measured = withContext(nativeDispatcher) { nativeBridge.getStats() }
                if (sessionId != nativeSessionId) return@launch
                _telemetry.value = (measured ?: StreamTelemetry(activeCodec = currentConfig.codec))
                    .copy(activeTransport = _state.value.activeTransport)
                delay(1000L)
            }
        }
    }

    override suspend fun disconnect() = operations.withLock { disconnectLocked() }

    private suspend fun disconnectLocked() {
        connectJob?.cancelAndJoin()
        connectJob = null
        pollJob?.cancelAndJoin()
        pollJob = null
        withContext(nativeDispatcher) { stopNative() }
        _telemetry.value = StreamTelemetry()
        _state.update {
            it.copy(
                status = StreamConnectionStatus.Disconnected,
                activeTransport = StreamTransportMode.AUTO,
                errorMessage = null,
                pairingPin = null,
                stage = null,
                connectedEpochMs = null,
            )
        }
    }

    private fun stopNative() {
        synchronized(surfaceLock) {
            nativeSessionId++
            nativeSessionActive = false
        }
        nativeBridge.stop()
        nativeBridge.listener = null
        nativeBridge.negotiatedUdpPortListener = null
        mediaForwards?.close()
        mediaForwards = null
    }

    override fun attachSurface(surface: Surface) {
        synchronized(surfaceLock) {
            attachedSurface = surface
            if (nativeSessionActive) nativeBridge.setSurface(surface)
        }
    }

    override fun detachSurface() {
        synchronized(surfaceLock) { detachCurrent() }
    }

    override fun detachSurface(surface: Surface) {
        // A window closing must not disturb the stream if another window already took over rendering.
        synchronized(surfaceLock) {
            if (attachedSurface === surface) detachCurrent()
        }
    }

    // Caller holds surfaceLock.
    private fun detachCurrent() {
        attachedSurface = null
        if (nativeSessionActive) {
            // Keep the session alive; frames are dropped until a surface returns (an IDR is then requested).
            nativeBridge.setSurface(null)
        }
    }

    override suspend fun sendInput(event: StreamInputEvent) {
        val state = _state.value
        if (state.status != StreamConnectionStatus.Connected || !state.activeTransport.inApp) return
        when (event) {
            is StreamInputEvent.MouseMove -> nativeBridge.sendMouseMove(event.deltaX, event.deltaY)
            is StreamInputEvent.MousePosition ->
                nativeBridge.sendMousePosition(event.x, event.y, event.referenceWidth, event.referenceHeight)
            is StreamInputEvent.MouseButton -> nativeBridge.sendMouseButton(event.button, event.down)
            is StreamInputEvent.Key -> nativeBridge.sendKeyboard(event.keyCode, event.keyAction, event.modifiers)
            is StreamInputEvent.Scroll -> nativeBridge.sendScroll(event.scrollAmount)
            is StreamInputEvent.HighResScroll -> nativeBridge.sendHighResScroll(event.amount)
            is StreamInputEvent.HighResHScroll -> nativeBridge.sendHighResHScroll(event.amount)
        }
    }

    override suspend fun discoverApps(config: StreamConfig): AppDiscovery =
        routes.gateway(routes.resolve(config), config.hostIp).discoverApps(config.hostIp)

    override suspend fun updateConfig(config: StreamConfig) {
        currentConfig = config
        if (_state.value.status == StreamConnectionStatus.Connected) {
            connect(config)
        }
    }

    override fun buildExternalMoonlightIntent(context: Context): Intent {
        val pm = context.packageManager

        // Try Moonlight first, then Artemis. Moonlight Android reads no HOST/PORT extras, so none are added.
        val launchIntent = pm?.getLaunchIntentForPackage(MOONLIGHT_PACKAGE)
            ?: pm?.getLaunchIntentForPackage(ARTEMIS_PACKAGE)

        return launchIntent?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$ARTEMIS_PACKAGE")).apply {
            // Neither app is installed: send the user to the store listing.
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
