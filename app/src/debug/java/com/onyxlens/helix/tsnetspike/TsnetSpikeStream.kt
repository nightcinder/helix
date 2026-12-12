package com.onyxlens.helix.tsnetspike

import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.onyxlens.helix.auth.InMemoryCryptoStore
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.stream.MoonlightNativeBridge
import com.onyxlens.helix.stream.NativeStartParams
import com.onyxlens.helix.stream.NativeStreamEvent
import com.onyxlens.helix.stream.nv.DefaultNvGateway
import com.onyxlens.helix.stream.nv.NvCrypto
import com.onyxlens.helix.stream.nv.NvGateway
import com.onyxlens.helix.stream.nv.NvIdentityStore
import com.onyxlens.helix.stream.nv.NvLaunch
import com.onyxlens.helix.stream.nv.PairResult
import com.onyxlens.helix.stream.nv.PairingCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

internal class TsnetSpikeStream(
    private val ui: MutableStateFlow<SpikeUi>,
    private val gateway: NvGateway = DefaultNvGateway(NvIdentityStore(InMemoryCryptoStore())),
) {
    private val video = SpikeVideoDiagnostics()
    private val bridge = MoonlightNativeBridge().apply { videoDecoderCandidates = video::decoderCandidates }
    private val config = StreamConfig(
        hostIp = LOOPBACK,
        resolution = StreamResolution.HD_1080P,
    )

    suspend fun run(routes: SpikeForwards, window: Surface) {
        ui.update { it.copy(active = true, stage = "Checking pairing", error = null, ports = emptyMap()) }
        val events = Channel<NativeStreamEvent>(Channel.UNLIMITED)
        try {
            val params = prepare(routes)
            wireCallbacks(routes, events)
            val accepted = withContext(Dispatchers.IO) { bridge.start(params, window) }
            if (!accepted) throw IOException("The native stream engine could not start.")
            observe(events)
        } catch (failure: IOException) {
            ui.update { it.copy(error = failure.message ?: "Stream setup failed.") }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                bridge.stop()
                bridge.negotiatedUdpPortListener = null
                events.cancel()
                routes.reset()
                ui.update {
                    it.copy(
                        active = false, stage = "", pin = null, stats = null,
                        videoStats = null, decoderHardware = null, cpuPercent = null, ready = false,
                    )
                }
            }
        }
    }

    private suspend fun prepare(routes: SpikeForwards): NativeStartParams = withContext(Dispatchers.IO) {
        if (!MoonlightNativeBridge.isLibraryLoaded) throw IOException("The native stream library is unavailable.")
        nativeParams(routes, requestLaunch(routes::bindPairingPorts))
    }

    internal suspend fun requestLaunch(bindPairingPorts: () -> Unit): NvLaunch {
        // Teardown closes all forwards even when the tailnet node stays Running.
        bindPairingPorts()
        if (gateway.checkPairing(LOOPBACK) == PairingCheck.NotPaired) pair()
        ui.update { it.copy(stage = "Launching stream", pin = null) }
        return gateway.launch(LOOPBACK, config, bridge.launchQueryParameters())
    }

    private suspend fun pair() {
        val pin = NvCrypto.generatePin()
        ui.update { it.copy(stage = "Enter this PIN in Vibepollo", pin = pin) }
        val error = when (val result = gateway.pair(LOOPBACK, pin)) {
            is PairResult.Paired -> null
            PairResult.PinWrong -> "Vibepollo rejected the PIN."
            PairResult.AlreadyInProgress -> "Vibepollo already has a pairing request."
            is PairResult.Failed -> result.reason
        }
        if (error != null) throw IOException(error)
    }

    private fun nativeParams(routes: SpikeForwards, launch: NvLaunch): NativeStartParams {
        val url = Uri.parse(launch.rtspSessionUrl)
        val port = url.port.takeIf { it in 1..MAX_PORT } ?: DEFAULT_RTSP_PORT
        routes.bind("tcp", port)
        ui.update { it.copy(stage = "Starting ${launch.appTitle}", ports = mapOf("RTSP TCP" to port)) }
        return NativeStartParams(
            host = LOOPBACK,
            appVersion = launch.appVersion,
            gfeVersion = launch.gfeVersion,
            rtspSessionUrl = url.buildUpon().encodedAuthority("$LOOPBACK:$port").build().toString(),
            serverCodecModeSupport = launch.serverCodecModeSupport,
            width = config.width,
            height = config.height,
            fps = config.fps,
            bitrateKbps = config.bitrateKbps,
            supportedVideoFormats = MoonlightNativeBridge.supportedVideoFormats(config.codec),
            riKey = launch.riKey,
            riKeyId = launch.riKeyId,
            smallRemotePackets = true,
        )
    }

    private fun wireCallbacks(routes: SpikeForwards, events: Channel<NativeStreamEvent>) {
        bridge.listener = { events.trySend(it) }
        bridge.negotiatedUdpPortListener = { name, port ->
            try {
                routes.bind("udp", port)
                ui.update { it.copy(ports = it.ports + ("$name UDP" to port)) }
            } catch (failure: IOException) {
                events.close(IOException("Could not bind $name UDP port $port.", failure))
            }
        }
    }

    private suspend fun observe(events: Channel<NativeStreamEvent>) = coroutineScope {
        var telemetry: Job? = null
        try {
            for (event in events) {
                event.failureMessage()?.let { throw IOException(it) }
                when (event) {
                    is NativeStreamEvent.StageStarting -> ui.update { it.copy(stage = event.name) }
                    is NativeStreamEvent.ConnectionStatus -> if (telemetry != null) {
                        ui.update { it.copy(stage = if (event.poor) "Streaming · poor connection" else "Streaming") }
                    }
                    NativeStreamEvent.ConnectionStarted -> {
                        ui.update { it.copy(stage = "Streaming") }
                        telemetry = launch { pollStats() }
                    }
                    is NativeStreamEvent.ConnectionTerminated -> break
                    else -> Unit
                }
            }
        } finally {
            telemetry?.cancel()
        }
    }

    private suspend fun pollStats() = withContext(Dispatchers.IO) {
        var cpu = Process.getElapsedCpuTime()
        var clock = SystemClock.elapsedRealtime()
        while (isActive) {
            delay(POLL_INTERVAL_MS)
            val nowCpu = Process.getElapsedCpuTime()
            val nowClock = SystemClock.elapsedRealtime()
            val percent = (ONE_CORE_PERCENT * (nowCpu - cpu) / (nowClock - clock).coerceAtLeast(1)).toInt()
            publishStats(percent)
            cpu = nowCpu
            clock = nowClock
        }
    }

    private fun publishStats(cpuPercent: Int) {
        val stats = bridge.getStats()
        val videoStats = stats?.let { video.readNative() }
        val name = videoStats?.decoderName
        val hardware = name?.let(video::decoderHardware)
        if (name != null && name != ui.value.videoStats?.decoderName && hardware != true) {
            Log.w(TAG, "Decoder fallback: $name (hardware ${hardware ?: "unknown"})")
        }
        ui.update {
            it.copy(stats = stats, videoStats = videoStats, decoderHardware = hardware, cpuPercent = cpuPercent)
        }
    }

    private companion object {
        const val MAX_PORT = 65535
        const val ONE_CORE_PERCENT = 100
        const val POLL_INTERVAL_MS = 1000L
        const val TAG = "HelixTsnetSpike"
    }
}

private fun NativeStreamEvent.failureMessage(): String? = when (this) {
    is NativeStreamEvent.StageFailed -> "$name failed ($errorCode)."
    is NativeStreamEvent.StartResult -> if (result == 0) null else "Moonlight start failed ($result)."
    is NativeStreamEvent.ConnectionTerminated -> if (errorCode == 0) null else "Moonlight disconnected ($errorCode)."
    else -> null
}
