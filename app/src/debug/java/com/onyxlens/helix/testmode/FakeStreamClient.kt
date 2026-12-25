package com.onyxlens.helix.testmode

import android.view.Surface
import com.onyxlens.helix.core.model.AppDiscovery
import com.onyxlens.helix.core.model.HostApp
import com.onyxlens.helix.core.model.HostAppCatalog
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.stream.MoonlightStreamClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.ConnectException

/**
 * Streams without a PC and without a picture: every host of [TestFixtures] behaves in its own way, so that each state
 * of the launch screen can be looked at. No socket is opened.
 *
 * - `core` starts, `nas` asks for a PIN first, `lab` has a game open, `desktop` and `edge` do not answer.
 */
internal class FakeStreamClient(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : MoonlightStreamClient {

    private val _state = MutableStateFlow(StreamConnectionState())
    override val state: StateFlow<StreamConnectionState> = _state.asStateFlow()

    private val _telemetry = MutableStateFlow(StreamTelemetry())
    override val telemetry: StateFlow<StreamTelemetry> = _telemetry.asStateFlow()

    private val paired = MutableStateFlow(setOf(CORE, LAB))
    private val openApp = MutableStateFlow(mapOf(LAB to GAME.id))
    private var session: Job? = null

    override suspend fun connect(config: StreamConfig) {
        disconnect()
        _state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connecting,
            targetHostIp = config.hostIp,
            targetApp = config.appTitle,
            stage = "Checking network",
        )
        session = scope.launch { start(config) }
    }

    private suspend fun start(config: StreamConfig) {
        delay(STEP_MS)
        if (config.hostIp !in ANSWERING) {
            return fail(StreamFailure.NO_ANSWER, "The PC did not answer.")
        }
        if (config.hostIp !in paired.value) {
            _state.update { it.copy(status = StreamConnectionStatus.Pairing, pairingPin = PIN, stage = null) }
            delay(PAIRING_MS)
            paired.update { it + config.hostIp }
            _state.update { it.copy(status = StreamConnectionStatus.Connecting, pairingPin = null) }
        }
        _state.update { it.copy(stage = "Launching session on host") }
        delay(STEP_MS)
        val app = config.appId ?: DESKTOP.id
        val open = openApp.value[config.hostIp]
        if (open != null && open != app && !config.replaceRunningApp) {
            return fail(StreamFailure.REFUSED, "Another app is running on the host")
        }
        openApp.update { it + (config.hostIp to app) }
        _state.update {
            it.copy(
                status = StreamConnectionStatus.Connected,
                activeTransport = StreamTransportMode.DIRECT_UDP,
                connectedEpochMs = System.currentTimeMillis(),
                stage = null,
            )
        }
        _telemetry.value = StreamTelemetry(fps = 60.0, rttMs = 4, activeTransport = StreamTransportMode.DIRECT_UDP)
    }

    private fun fail(failure: StreamFailure, message: String) = _state.update {
        it.copy(status = StreamConnectionStatus.Error, failure = failure, errorMessage = message, stage = null)
    }

    override suspend fun disconnect() {
        session?.cancelAndJoin()
        session = null
        _telemetry.value = StreamTelemetry()
        _state.update { StreamConnectionState(targetHostIp = it.targetHostIp) }
    }

    override suspend fun discoverApps(config: StreamConfig): AppDiscovery {
        delay(STEP_MS)
        return when (config.hostIp) {
            !in ANSWERING -> throw ConnectException("failed to connect to /${config.hostIp}")
            !in paired.value -> AppDiscovery.Unpaired
            else -> AppDiscovery.Loaded(HostAppCatalog(listOf(DESKTOP, GAME), openApp.value[config.hostIp] ?: 0))
        }
    }

    override suspend fun forgetPairing(config: StreamConfig) {
        disconnect()
        paired.update { it - config.hostIp }
        _state.update { it.copy(status = StreamConnectionStatus.NotPaired) }
    }

    override fun cancelPairing() {
        if (_state.value.status != StreamConnectionStatus.Pairing) return
        session?.cancel()
        _state.update { it.copy(status = StreamConnectionStatus.NotPaired, pairingPin = null) }
    }

    override suspend fun updateConfig(config: StreamConfig) {
        if (_state.value.status == StreamConnectionStatus.Connected) connect(config)
    }

    override fun attachSurface(surface: Surface) = Unit

    override fun detachSurface() = Unit

    override suspend fun sendInput(event: StreamInputEvent) = Unit

    private companion object {
        const val CORE = "192.0.2.10"
        const val NAS = "192.0.2.11"
        const val LAB = "192.0.2.40"
        const val PIN = "4821"
        const val STEP_MS = 1_000L
        const val PAIRING_MS = 6_000L
        val ANSWERING = setOf(CORE, NAS, LAB)
        val DESKTOP = HostApp(1, "Desktop")
        val GAME = HostApp(2, "Game")
    }
}
