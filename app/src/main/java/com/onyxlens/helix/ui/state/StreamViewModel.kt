package com.onyxlens.helix.ui.state

import android.util.Log
import android.view.Surface
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.onyxlens.helix.core.model.AppDiscovery
import com.onyxlens.helix.core.model.ClipboardSyncState
import com.onyxlens.helix.core.model.HostApp
import com.onyxlens.helix.core.model.HostAppCatalog
import com.onyxlens.helix.core.model.StreamCodec
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.core.model.StreamResolution
import com.onyxlens.helix.core.model.StreamTelemetry
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.ClipboardBridge
import com.onyxlens.helix.core.stream.MoonlightStreamClient
import com.onyxlens.helix.core.stream.PcWaker
import com.onyxlens.helix.core.stream.StreamStarts
import com.onyxlens.helix.stream.inWords
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable

enum class AppListStatus { Idle, Loading, Loaded, Unpaired, Error }

/**
 * Pre-stream host app picker. [catalog] only ever holds what the host returned; on [AppListStatus.Error] it keeps
 * the last good answer (or null) and the stream stays launchable with the current [StreamConfig] selection.
 */
@Immutable
data class AppPickerState(
    val status: AppListStatus = AppListStatus.Idle,
    val catalog: HostAppCatalog? = null,
    val message: String? = null,
) {
    val apps: List<HostApp> get() = catalog?.apps.orEmpty()
}

@Immutable
data class StreamUiState(
    val streamState: StreamConnectionState = StreamConnectionState(),
    val telemetry: StreamTelemetry = StreamTelemetry(),
    val config: StreamConfig = StreamConfig(),
    val clipboardState: ClipboardSyncState = ClipboardSyncState(),
    val selectedHost: TermixHost? = null,
    val isSurfaceAttached: Boolean = false,
    val appPicker: AppPickerState = AppPickerState(),
    val errorMessage: String? = null,
    /** True while the Forget pairing confirm dialog is open; the destructive call only runs from [StreamViewModel.confirmForgetPairing]. */
    val confirmingForgetPairing: Boolean = false,
    /** Soft keyboard requested from the header's Keys menu; the input layer in the video well follows it. */
    val keyboardRequested: Boolean = false,
    /** Why Tailscale cannot reach the picked PC, or null when it can. The direct way may be open all the same. */
    val awayRefusal: String? = null,
    /** Set while a stream waits for its PC to wake up, and when that did not work. */
    val wake: WakeState? = null,
) {
    /** The one host name every surface shows: the picked Termix host, else the configured stream host. */
    val hostName: String? get() = selectedHost?.displayName?.takeIf { it.isNotBlank() }
        ?: config.hostName
        ?: config.hostIp.takeIf { it.isNotBlank() }

    fun toViewportState(): StreamViewportState = StreamViewportState(
        streamState = streamState,
        config = config,
        clipboardState = clipboardState,
        selectedHost = selectedHost,
        appPicker = appPicker,
        confirmingForgetPairing = confirmingForgetPairing,
        keyboardRequested = keyboardRequested,
        awayRefusal = awayRefusal,
        wake = wake,
    )
}

/**
 * Non-telemetry slice of [StreamUiState] observed by `StreamScreen`, `LaunchScreen`, and the Stream settings page.
 * Keeps high-frequency [StreamTelemetry] ticks from recomposing the video surface or launch/settings chrome.
 */
@Immutable
data class StreamViewportState(
    val streamState: StreamConnectionState = StreamConnectionState(),
    val config: StreamConfig = StreamConfig(),
    val clipboardState: ClipboardSyncState = ClipboardSyncState(),
    val selectedHost: TermixHost? = null,
    val appPicker: AppPickerState = AppPickerState(),
    val confirmingForgetPairing: Boolean = false,
    val keyboardRequested: Boolean = false,
    val awayRefusal: String? = null,
    val wake: WakeState? = null,
) {
    val hostName: String? get() = selectedHost?.displayName?.takeIf { it.isNotBlank() }
        ?: config.hostName
        ?: config.hostIp.takeIf { it.isNotBlank() }
}

@Stable
class StreamViewModel(
    private val streamClient: MoonlightStreamClient,
    private val clipboardBridge: ClipboardBridge,
) : ViewModel() {

    /**
     * What the client is busy with as this window opens. Back closes the app while the stream goes on, so the next
     * window takes over the PC, the app and the settings, and is as responsible for the stream as the one before.
     */
    private val found: StreamConfig? = streamClient.state.value.session

    private val _uiState = MutableStateFlow(
        (found?.copy(replaceRunningApp = false, resumeOnly = false, start = 0) ?: StreamConfig()).let {
            StreamUiState(config = it, awayRefusal = streamClient.awayRefusal(it.hostIp))
        },
    )
    val uiState: StateFlow<StreamUiState> = _uiState.asStateFlow()

    /** The numbers of all starts that were asked for here and not by another window, and of the one [found]. */
    private val myStarts = listOfNotNull(found?.start).toMutableSet()

    private fun nextStart(): Long = StreamStarts.next().also { myStarts += it }

    /** The last thing the stream client was asked for, see [send]. */
    private var lastCommand: Job? = null

    /** The one wait for a PC that wakes up, with its job. It may be over already. */
    private var wait: WakeAndStart? = null
    private var waitJob: Job? = null

    private var appsJob: Job? = null

    // After everything above: what the client shows already is handled at once, and that needs it.
    init {
        observeStreamState()
        observeTelemetry()
        observeClipboardState()
        observeChoices()
    }

    /** What another window chose on its Stream page shows here as well. */
    private fun observeChoices() {
        viewModelScope.launch {
            streamClient.choices.filterNotNull().collect { chosen ->
                _uiState.update { it.copy(config = it.config.withChoicesOf(chosen)) }
            }
        }
    }

    private fun observeStreamState() {
        viewModelScope.launch {
            streamClient.state.collect { state ->
                val before = _uiState.value.streamState
                val becameConnected = state.status == StreamConnectionStatus.Connected && state.status != before.status
                val wasRefused = state.failure == StreamFailure.REFUSED && before.failure != state.failure
                _uiState.update { current ->
                    current.copy(
                        streamState = state,
                        errorMessage = state.errorMessage ?: current.errorMessage,
                        // The soft keyboard belongs to a live session; it never outlives one.
                        keyboardRequested = current.keyboardRequested && state.status == StreamConnectionStatus.Connected,
                    )
                }
                // First connect pairs an unpaired host and may change what is running: re-read /applist.
                // A refusal may come from an app that was started on the PC since the list was read.
                if (becameConnected || wasRefused) refreshApps()
                leaveOtherPcAlone()
            }
        }
    }

    private fun observeTelemetry() {
        viewModelScope.launch {
            streamClient.telemetry.collect { telemetry ->
                _uiState.update { it.copy(telemetry = telemetry) }
            }
        }
    }

    private fun observeClipboardState() {
        viewModelScope.launch {
            clipboardBridge.state.collect { clipState ->
                _uiState.update { it.copy(clipboardState = clipState) }
            }
        }
    }

    /**
     * Picks the PC to stream from. The app and the errors of the PC before it do not come along. Picking the same one
     * again, as a layout does each time its stream comes into view, only takes over what Termix knows about it now.
     */
    fun selectHost(host: TermixHost) {
        val address = host.ip.ifBlank { StreamConfig.DEFAULT_HOST_IP }
        val before = _uiState.value
        // Without a pick the launch screen already shows the PC at the configured address.
        val samePc = before.config.hostIp == address && before.selectedHost?.isSamePcAs(host) != false
        if (!samePc) endWait()
        _uiState.update {
            val name = host.displayName.takeIf { known -> known.isNotBlank() }
            val config = if (it.config.hostIp == address) {
                it.config.copy(hostName = name)
            } else {
                it.config.copy(
                    hostIp = address,
                    hostName = name,
                    appId = null,
                    appTitle = StreamConfig.DEFAULT_APP_TITLE,
                )
            }
            it.copy(
                selectedHost = host,
                config = config,
                appPicker = if (samePc) it.appPicker else AppPickerState(),
                confirmingForgetPairing = it.confirmingForgetPairing && samePc,
                errorMessage = it.errorMessage.takeIf { samePc },
                awayRefusal = streamClient.awayRefusal(address),
            )
        }
        val messageLeft = before.streamState.status in OVER && before.streamState != StreamConnectionState()
        if (!samePc && messageLeft) disconnect() else leaveOtherPcAlone()
        refreshApps()
    }

    /**
     * A stream that broke off does not come back once another PC is picked: nobody waits for it any more. One that
     * another window started is left to that window.
     */
    private fun leaveOtherPcAlone() {
        val state = _uiState.value
        val session = state.streamState.session ?: return
        val comesBack = state.streamState.status == StreamConnectionStatus.Reconnecting
        val otherPc = session.hostIp != state.config.hostIp
        if (comesBack && otherPc && session.start in myStarts) endSession(setOf(session.start))
    }

    /** After a sign-out: the picked PC and its apps belong to the account that is gone. The choices stay. */
    fun forgetPc() {
        endWait()
        appsJob?.cancel()
        myStarts.clear()
        _uiState.update {
            StreamUiState(
                streamState = it.streamState,
                telemetry = it.telemetry,
                config = StreamConfig().withChoicesOf(it.config),
                clipboardState = it.clipboardState,
                isSurfaceAttached = it.isSurfaceAttached,
                awayRefusal = streamClient.awayRefusal(StreamConfig.DEFAULT_HOST_IP),
            )
        }
    }

    /** Re-reads `/applist` and `/serverinfo` for the target host. Unpaired hosts are not queried. */
    fun refreshApps() {
        appsJob?.cancel()
        val config = _uiState.value.config
        if (config.hostIp.isBlank()) return
        _uiState.update { it.copy(appPicker = it.appPicker.copy(status = AppListStatus.Loading, message = null)) }
        appsJob = viewModelScope.launch {
            val picker = try {
                when (val result = streamClient.discoverApps(config)) {
                    is AppDiscovery.Loaded -> AppPickerState(AppListStatus.Loaded, result.catalog)
                    AppDiscovery.Unpaired -> AppPickerState(
                        AppListStatus.Unpaired,
                        message = "The list comes after the first start, which pairs this device.",
                    )
                    is AppDiscovery.Unavailable -> failedPicker(result.reason)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w("HelixStream", "The app list did not come", e)
                failedPicker((e as? IOException)?.inWords() ?: "The app list could not be read.")
            }
            _uiState.update {
                // The answer of another PC is worth nothing here, however late it comes.
                if (it.config.hostIp != config.hostIp) return@update it
                it.copy(appPicker = picker, config = reconcileSelection(it.config, picker))
            }
        }
    }

    private fun failedPicker(reason: String) =
        AppPickerState(AppListStatus.Error, _uiState.value.appPicker.catalog, reason)

    /** Keeps the chosen app id in step with the host's list; never invents an entry. */
    private fun reconcileSelection(config: StreamConfig, picker: AppPickerState): StreamConfig {
        val apps = picker.apps
        if (picker.status != AppListStatus.Loaded || apps.isEmpty()) return config
        val current = apps.firstOrNull { it.id == config.appId }
            ?: apps.firstOrNull { config.appId == null && it.title.equals(config.appTitle, ignoreCase = true) }
            ?: apps.firstOrNull { it.title.equals(StreamConfig.DEFAULT_APP_TITLE, ignoreCase = true) }
            ?: apps.first()
        return config.copy(appId = current.id, appTitle = current.title)
    }

    fun selectApp(app: HostApp) {
        _uiState.update {
            it.copy(config = it.config.copy(appId = app.id, appTitle = app.title, replaceRunningApp = false))
        }
    }

    /** Goes back to the app that already runs on the PC. */
    fun resumeRunningApp() {
        _uiState.value.appPicker.catalog?.runningApp?.let(::selectApp)
        connect()
    }

    /** Ends the app that runs on the PC and opens the chosen one. Only this one start may do that. */
    fun closeRunningAppAndStart() = connect(replaceRunningApp = true)

    fun connect() = connect(replaceRunningApp = false)

    private fun connect(replaceRunningApp: Boolean) {
        // First, or a wake that failed would hide why nothing starts.
        endWait()
        val picker = _uiState.value.appPicker
        if (picker.status == AppListStatus.Loaded && picker.apps.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Host has no apps to stream") }
            return
        }
        _uiState.update { it.copy(errorMessage = null) }
        // What is on the screen now is what was asked for, also when an earlier command holds this one up.
        val config = _uiState.value.config.copy(replaceRunningApp = replaceRunningApp, start = nextStart())
        send { streamClient.connect(config) }
    }

    /**
     * What the stream client has to do reaches it in the order of the presses. Without this a Cancel that takes a
     * moment could end the stream that was started right after it.
     */
    private fun send(command: suspend () -> Unit) {
        val before = lastCommand
        lastCommand = viewModelScope.launch {
            before?.join()
            command()
        }
    }

    /** Ends the session with one of these numbers. One that has taken its place, here or in another window, stays. */
    private fun endSession(starts: Set<Long>) = send {
        val session = streamClient.state.value.session
        if (session == null || session.start in starts) streamClient.disconnect()
    }

    /** Wakes [host] through [waker] and starts the stream by itself once the PC takes one. */
    fun wakeAndStart(host: TermixHost, waker: PcWaker) {
        selectHost(host)
        endWait()
        // Another window streams. The screen says so by itself, and a wake would end at once.
        val session = streamClient.state.value
        if (session.status.isUnderWay && session.session?.start !in myStarts) return
        _uiState.update { it.copy(wake = WakeState.Waiting(host)) }
        val next = WakeAndStart(
            host = host,
            waker = waker,
            client = streamClient,
            config = { _uiState.value.config },
            nextStart = ::nextStart,
            show = { wake -> _uiState.update { it.copy(wake = wake) } },
            onSignedOut = ::endWait,
        )
        val before = lastCommand
        wait = next
        waitJob = viewModelScope.launch {
            before?.join()
            next.run()
        }
    }

    /** Ends a wait for a PC and takes it off the screen. A stream that it was just starting ends too. */
    private fun endWait() {
        _uiState.update { it.copy(wake = null) }
        val ended = wait ?: return
        val start = ended.startUnderWay
        waitJob?.cancel()
        wait = null
        waitJob = null
        if (start == null) return
        send { ended.startToLand() }
        endSession(setOf(start))
    }

    /** The window is gone, and with it the scope that would end a start of a wait: nobody looks at that one. */
    override fun onCleared() {
        val ended = wait ?: return
        val start = ended.startUnderWay ?: return
        CoroutineScope(Dispatchers.Main.immediate + NonCancellable).launch {
            ended.startToLand()
            if (streamClient.state.value.session?.start == start) streamClient.disconnect()
        }
    }

    private var launchScreens = 0
    private var leaving: Job? = null

    /**
     * A launch screen came into view or left it; several windows can show one. A wait that nobody looks at any more
     * ends, or a stream would start behind the user's back.
     */
    fun onLaunchScreen(shown: Boolean) {
        launchScreens += if (shown) 1 else -1
        leaving?.cancel()
        if (launchScreens > 0 || _uiState.value.wake !is WakeState.Waiting) return
        leaving = viewModelScope.launch {
            // A new layout or a turned device takes the screen away for a moment only.
            delay(LEFT_FOR_GOOD_MS)
            endWait()
        }
    }

    /** Puts an error away and shows Start again. Does nothing to a stream that runs. */
    fun dismissError() {
        val state = _uiState.value
        val start = state.streamState.session?.start
        endWait()
        // What failed on the screen was the wake. The error behind it may be news for another window.
        if (state.wake is WakeState.Failed && start !in myStarts) return
        if (state.streamState.status in OVER) endSession(setOfNotNull(start))
    }

    /** Ends what the screen shows and what was asked for here. */
    fun disconnect() {
        endWait()
        endSession(myStarts + setOfNotNull(_uiState.value.streamState.session?.start))
    }

    fun toggleKeyboard() {
        _uiState.update { it.copy(keyboardRequested = !it.keyboardRequested) }
    }

    fun attachSurface(surface: Surface) {
        streamClient.attachSurface(surface)
        _uiState.update { it.copy(isSurfaceAttached = true) }
    }

    fun detachSurface() {
        streamClient.detachSurface()
        _uiState.update { it.copy(isSurfaceAttached = false) }
    }

    /** Called when a window's surface goes away; ignored by the client unless it is the rendering surface. */
    fun detachSurface(surface: Surface) {
        streamClient.detachSurface(surface)
        _uiState.update { it.copy(isSurfaceAttached = false) }
    }

    fun cancelPairing() {
        streamClient.cancelPairing()
    }

    fun requestForgetPairing() {
        _uiState.update { it.copy(confirmingForgetPairing = true) }
    }

    fun cancelForgetPairing() {
        _uiState.update { it.copy(confirmingForgetPairing = false) }
    }

    fun confirmForgetPairing() {
        if (!_uiState.value.confirmingForgetPairing) return
        val config = _uiState.value.config
        _uiState.update { it.copy(confirmingForgetPairing = false) }
        // The question may be old by now. Forgetting ends every session, and this one was not asked about.
        if (_uiState.value.streamState.status !in OVER) return
        endWait()
        send { streamClient.forgetPairing(config) }
    }

    private fun change(updated: StreamConfig) {
        if (updated == _uiState.value.config) return
        _uiState.update { it.copy(config = updated) }
        // Every window gets it now. The stream can need a moment, and more can be chosen meanwhile.
        streamClient.choices.value = updated
        // A stream that runs starts again with this, and then it is the one that was asked for here.
        send { streamClient.updateConfig(updated.copy(start = nextStart())) }
    }

    fun setTransportMode(mode: StreamTransportMode) {
        val updated = _uiState.value.config.copy(transportMode = mode)
        change(updated)
    }

    fun setCodec(codec: StreamCodec) {
        val updated = _uiState.value.config.copy(codec = codec)
        change(updated)
    }

    fun setResolution(resolution: StreamResolution) {
        val updated = _uiState.value.config.copy(
            resolution = resolution,
            bitrateKbps = resolution.recommendedBitrateKbps,
        )
        change(updated)
    }

    fun sendInput(event: StreamInputEvent) {
        viewModelScope.launch {
            streamClient.sendInput(event)
        }
    }

    fun setAtHomeCheck(atHome: suspend () -> Boolean) = streamClient.setAtHomeCheck(atHome)

    fun toggleAutoSyncClipboard(enabled: Boolean) {
        clipboardBridge.setAutoSync(enabled)
    }

    fun pullClipboard() {
        viewModelScope.launch {
            clipboardBridge.pullFromRemote()
        }
    }

    fun pushClipboard(text: String) {
        viewModelScope.launch {
            clipboardBridge.pushToRemote(text)
        }
    }

    fun pushLocalClipboard() {
        viewModelScope.launch {
            clipboardBridge.pushLocalClipboard()
        }
    }

    fun pasteToTerminal(text: String) {
        viewModelScope.launch {
            clipboardBridge.pasteToActiveTerminal(text)
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    companion object {
        private const val LEFT_FOR_GOOD_MS = 2_000L

        /** No session is under way; what is left of the last one is at most a message. */
        private val OVER = setOf(
            StreamConnectionStatus.Disconnected,
            StreamConnectionStatus.Error,
            StreamConnectionStatus.NotPaired,
        )

        fun provideFactory(
            streamClient: MoonlightStreamClient,
            clipboardBridge: ClipboardBridge,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return StreamViewModel(streamClient, clipboardBridge) as T
            }
        }
    }
}
