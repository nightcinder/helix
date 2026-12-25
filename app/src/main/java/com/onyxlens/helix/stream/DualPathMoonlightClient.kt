package com.onyxlens.helix.stream

import android.util.Log
import android.view.Surface
import com.onyxlens.helix.core.model.AppDiscovery
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.stream.MoonlightStreamClient
import com.onyxlens.helix.core.stream.PcAnswer
import com.onyxlens.helix.stream.nv.NvCrypto
import com.onyxlens.helix.stream.nv.NvGateway
import com.onyxlens.helix.stream.nv.NvHttpException
import com.onyxlens.helix.stream.nv.NvIdentityStore
import com.onyxlens.helix.stream.nv.NvLaunch
import com.onyxlens.helix.stream.nv.NvNothingRunsException
import com.onyxlens.helix.stream.nv.PairResult
import com.onyxlens.helix.stream.nv.PairingCheck
import com.onyxlens.helix.tailnet.LOOPBACK
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
        private const val TAG = "HelixStream"
        private const val MAX_PORT = 65535
        private const val STATS_MS = 1_000L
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

    private val surfaceLock = Any()

    /** Every window that can show the stream, the newest last. The newest one renders. Guarded by surfaceLock. */
    private val surfaces = mutableListOf<Surface>()

    /** Runs from the start of a session to its end, with every try to bring it back. */
    @Volatile
    private var sessionJob: Job? = null
    private val operations = Mutex()

    // Mutated on nativeDispatcher. JNI invokes bind synchronously before a negotiated port is used.
    private var mediaForwards: StreamForwards? = null

    /** Identifies the live native session; events carrying an older id are ignored. */
    @Volatile
    private var nativeSessionId = 0

    /** Guarded by surfaceLock. Surface changes reach JNI only after native start returns. */
    private var nativeSessionActive = false

    /** Written by [on] only. */
    private val session = MutableStateFlow(StreamSession())
    private val sessionLock = Any()

    private val _state = MutableStateFlow(session.value.shown)
    override val state: StateFlow<StreamConnectionState> = _state.asStateFlow()

    private val _telemetry = MutableStateFlow(StreamTelemetry())
    override val telemetry: StateFlow<StreamTelemetry> = _telemetry.asStateFlow()

    private val _choices = MutableStateFlow<StreamConfig?>(null)
    override val choices: StateFlow<StreamConfig?> = _choices.asStateFlow()

    override fun choose(config: StreamConfig) {
        _choices.value = config
    }

    /** Tells the record of the session what has happened. True when that changed anything. */
    private fun on(event: StreamSession.() -> StreamSession): Boolean = synchronized(sessionLock) {
        val before = session.value
        val after = before.event()
        session.value = after
        _state.value = session.value.shown
        after != before
    }

    override suspend fun connect(config: StreamConfig) = operations.withLock { startLocked(config) }

    override suspend fun connectIfFree(config: StreamConfig): Boolean = operations.withLock {
        if (state.value.status.isUnderWay) return@withLock false
        startLocked(config)
        true
    }

    /** Once begun it goes through: a window that closes now must not leave half a session behind. */
    private suspend fun startLocked(config: StreamConfig) = withContext(NonCancellable) {
        disconnectLocked()
        on { StreamSession.starting(config) }
        sessionJob = clientScope.launch { runSession(config) }
    }

    /** Follows the record: it starts, watches and brings back until the session is over. */
    private suspend fun runSession(config: StreamConfig) {
        connectOnRoute(config)
        while (true) {
            val now = session.first { !it.isStarting }
            when {
                now.isRunning -> watchStream()
                now.isBetweenTries -> bringBack()
                else -> break
            }
        }
        withContext(nativeDispatcher) { stopNative() }
    }

    private suspend fun watchStream() = coroutineScope {
        val work = launch {
            launch { pollStats() }
            delay(StreamReconnects.STABLE_MS)
            on { ranWell() }
        }
        session.first { !it.isRunning }
        work.cancelAndJoin()
        _telemetry.value = StreamTelemetry()
    }

    /** Plans one try and makes it. The way to the PC is chosen again: the network may be another one by now. */
    private suspend fun bringBack() {
        session.value.lastEnd?.let { Log.w(TAG, it.message) }
        on { nextTry() }
        // The session before this try has to be gone, or the PC would get two at the same time.
        withContext(nativeDispatcher) { stopNative() }
        if (!session.value.isBetweenTries) return
        delay(StreamReconnects.PAUSE_MS * session.value.tries)
        on { tryBegins() }
        val inTime = withTimeoutOrNull(StreamReconnects.TRY_LIMIT_MS) {
            session.value.shown.session?.let { connectOnRoute(it) }
            session.first { !it.isStarting }
        }
        if (inTime == null) on { tryRanOut() }
    }

    private suspend fun connectOnRoute(config: StreamConfig) {
        val mode = routes.resolve(config)
        on { routeChosen(mode) }
        connectNative(config, mode)
    }

    private suspend fun connectNative(config: StreamConfig, mode: StreamTransportMode) {
        var answered = false
        try {
            if (mode == StreamTransportMode.TAILNET) setStage("Connecting to Tailscale")
            val gateway = routes.gateway(mode, config.hostIp)
            if (!nativeAvailable()) {
                failStream(StreamFailure.ENGINE, NATIVE_UNAVAILABLE_MESSAGE)
                return
            }

            val host = config.hostIp
            setStage("Checking pairing")
            val pairing = checkPairing(gateway, host)
            answered = true
            if (pairing is PairingCheck.NotPaired && !runPairing(gateway, host)) return

            setStage("Launching session on host")
            val launch = gateway.launch(host, config, nativeBridge.launchQueryParameters())
            on { launched(launch.appTitle) }
            setStage("Starting stream")
            startNative(config, launch, mode)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: NvNothingRunsException) {
            Log.w(TAG, "The app was closed on the PC", e)
            on { endedByHost() }
        } catch (e: IOException) {
            failStream(e, answered)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "The stream did not start", e)
            failStream(StreamFailure.ENGINE, "Stream setup failed")
        }
    }

    /** A PC that answers but does not say whether it knows this device: it is still starting, or it changed. */
    private suspend fun checkPairing(gateway: NvGateway, host: String): PairingCheck = try {
        gateway.checkPairing(host)
    } catch (e: NvHttpException) {
        throw StreamRouteException(StreamFailure.NOT_READY, e.message ?: "The host is not ready", cause = e)
    }

    /** Runs PIN pairing. Returns true when paired; otherwise the UI state already reflects why not. */
    private suspend fun runPairing(gateway: NvGateway, host: String): Boolean {
        val pin = pinGenerator()
        on { pairingAsked(pin) }
        if (session.value.shown.status != StreamConnectionStatus.Pairing) return false
        val result = try {
            gateway.pair(host, pin)
        } catch (e: IOException) {
            Log.w(TAG, "Pairing failed", e)
            PairResult.Failed(e.inWords(answered = true))
        }
        return when (result) {
            // Somebody may have cancelled in this moment. The pairing stays, but nothing starts.
            is PairResult.Paired -> on { paired() }
            PairResult.PinWrong -> {
                failStream(StreamFailure.PIN_REJECTED, "The host rejected the PIN")
                false
            }
            PairResult.AlreadyInProgress -> {
                failStream(StreamFailure.PAIRING_BUSY, "Another pairing is already in progress on the host")
                false
            }
            is PairResult.Failed -> {
                failStream(StreamFailure.PAIRING_FAILED, result.reason)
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
                // The PC did answer: what failed here is a relay port or the address it gave for the video.
                val message = e.message ?: "Could not open the video ports."
                throw StreamRouteException(StreamFailure.ENGINE, message, cause = e)
            }
        }
    }

    private fun startNativeOnDispatcher(config: StreamConfig, launch: NvLaunch, forwards: StreamForwards?) {
        val sessionId = ++nativeSessionId
        if (!on { engineBegins(sessionId) }) return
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
                    engineFailed(sessionId, e.message ?: "Could not forward a Moonlight media port.")
                    false
                }
            }
        }
        // Native start clears the previous window. Publish the current surface after that reset.
        val accepted = nativeBridge.start(params, null)
        synchronized(surfaceLock) {
            if (accepted && sessionId == nativeSessionId) {
                nativeSessionActive = true
                surfaces.lastOrNull()?.let { nativeBridge.setSurface(it) }
            }
        }
        if (!accepted) {
            stopNative()
            failStream(StreamFailure.ENGINE, "Could not start the native stream engine")
        }
    }

    /** The engine must not be stopped on the thread that calls this. [runSession] does it once the record says so. */
    private fun onNativeEvent(sessionId: Int, event: NativeStreamEvent) {
        when (event) {
            is NativeStreamEvent.StageStarting -> on { fromEngine(sessionId) { stage(prettyStage(event.name)) } }
            is NativeStreamEvent.StageComplete -> Unit
            is NativeStreamEvent.StageFailed ->
                engineFailed(sessionId, "${prettyStage(event.name)} failed (error ${event.errorCode})")
            NativeStreamEvent.ConnectionStarted ->
                on { fromEngine(sessionId) { connected(System.currentTimeMillis()) } }
            is NativeStreamEvent.StartResult ->
                if (event.result != 0) engineFailed(sessionId, "Could not start the stream (error ${event.result})")
            is NativeStreamEvent.ConnectionTerminated -> onTerminated(sessionId, event.errorCode)
            is NativeStreamEvent.ConnectionStatus -> Unit
        }
    }

    private fun onTerminated(sessionId: Int, errorCode: Int) {
        val lost = StreamEnd(StreamFailure.LOST, "Connection lost (error $errorCode)")
        val canComeBack = StreamReconnects.canComeBack(errorCode)
        on { fromEngine(sessionId) { if (errorCode == 0) endedByHost() else failed(lost, canComeBack) } }
    }

    private fun engineFailed(sessionId: Int, message: String) {
        on { fromEngine(sessionId) { failed(StreamEnd(StreamFailure.ENGINE, message)) } }
    }

    private fun failStream(error: IOException, answered: Boolean) {
        Log.w(TAG, "The stream did not start", error)
        val loginUrl = (error as? StreamRouteException)?.loginUrl
        failStream(error.toFailure(answered), error.inWords(answered), loginUrl)
    }

    private fun failStream(failure: StreamFailure, message: String, loginUrl: String? = null) {
        on { failed(StreamEnd(failure, message, loginUrl)) }
    }

    private fun setStage(name: String) {
        on { stage(name) }
    }

    private fun prettyStage(name: String): String =
        name.replaceFirstChar { c -> c.uppercaseChar() }

    override fun cancelPairing() {
        val job = sessionJob
        if (on { pairingCancelled() }) job?.cancel()
    }

    override suspend fun forgetPairing(config: StreamConfig) = operations.withLock {
        withContext(NonCancellable) {
            disconnectLocked()
            identityStore.clearPairing(config.hostIp)
            on { forgotten() }
        }

        try {
            routes.gateway(routes.resolve(config), config.hostIp).unpair(config.hostIp)
        } catch (_: IOException) {
            // The local pin is already gone if route setup or the host request fails.
        }
    }

    private suspend fun pollStats() {
        while (true) {
            // Only measured data: with no native data the telemetry stays zero.
            val measured = withContext(nativeDispatcher) { nativeBridge.getStats() }
            val shown = _state.value
            _telemetry.value = (measured ?: StreamTelemetry(activeCodec = shown.session?.codec ?: StreamCodec.HEVC))
                .copy(activeTransport = shown.activeTransport)
            delay(STATS_MS)
        }
    }

    override suspend fun disconnect() = withContext(NonCancellable) { operations.withLock { disconnectLocked() } }

    private suspend fun disconnectLocked() {
        sessionJob?.cancelAndJoin()
        sessionJob = null
        withContext(nativeDispatcher) { stopNative() }
        _telemetry.value = StreamTelemetry()
        on { disconnected() }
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
            surfaces.removeAll { it === surface }
            surfaces += surface
            if (nativeSessionActive) nativeBridge.setSurface(surface)
        }
    }

    override fun detachSurface() {
        synchronized(surfaceLock) {
            surfaces.clear()
            if (nativeSessionActive) nativeBridge.setSurface(null)
        }
    }

    override fun detachSurface(surface: Surface) {
        synchronized(surfaceLock) {
            // A window closing must not disturb the stream if another window already took over rendering.
            val wasRendering = surfaces.lastOrNull() === surface
            surfaces.removeAll { it === surface }
            // The window that showed the stream before gets it back. Without one the session stays alive and drops
            // frames until a surface returns (an IDR is then requested).
            if (wasRendering && nativeSessionActive) nativeBridge.setSurface(surfaces.lastOrNull())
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
        operations.withLock {
            val running = _state.value.session
            // The settings of another PC, or of a session that is over, change nothing here.
            if (running == null || running.hostIp != config.hostIp) return
            // Another app that was picked since is for the next start, not for this session.
            val changed = config.copy(
                hostName = config.hostName ?: running.hostName,
                appId = running.appId,
                appTitle = running.appTitle,
                replaceRunningApp = false,
            )
            on { settingsChanged(changed) }
            if (session.value.isRunning) startLocked(changed)
        }
    }

    override fun setAtHomeCheck(atHome: suspend () -> Boolean) {
        routes.atHome = atHome
    }

    override suspend fun ask(config: StreamConfig): PcAnswer = routes.ask(config)

    override fun awayRefusal(hostIp: String): String? = routes.awayRefusal(hostIp)
}
