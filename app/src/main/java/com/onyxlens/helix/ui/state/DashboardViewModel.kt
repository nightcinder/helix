package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.onyxlens.helix.core.api.HomelabRepository
import com.onyxlens.helix.core.auth.AuthManager
import com.onyxlens.helix.core.model.AuthError
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.model.GpuMetrics
import com.onyxlens.helix.core.model.HealthSummary
import com.onyxlens.helix.core.model.HomelabDefaults
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.PrometheusHostMetrics
import com.onyxlens.helix.core.model.SnippetExecutionResult
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.model.WolWakeResult
import com.onyxlens.helix.core.monitoring.MonitoringRepository
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.spatial.WorkspaceDisplayBackend
import com.onyxlens.helix.core.stream.PcWaker
import com.onyxlens.helix.monitoring.HostKeyMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The last snippet run that somebody started. Only its own events, a dismissal, a sign-out and another account or
 * server change it.
 */
@Immutable
sealed interface SnippetRun {
    data object Idle : SnippetRun
    data class Running(val id: Long, val snippetId: Long, val hostId: Long) : SnippetRun
    data class Answered(val id: Long, val result: SnippetExecutionResult) : SnippetRun
    data class Failed(val id: Long, val snippetId: Long, val hostId: Long, val reason: String) : SnippetRun
}

@Immutable
data class DashboardUiState(
    val authState: AuthSessionState = AuthSessionState(),
    val displayBackend: WorkspaceDisplayBackend = WorkspaceDisplayBackend.Standard2D,
    val hosts: List<TermixHost> = emptyList(),
    val selectedHostId: Long? = null,
    val liveMetrics: Map<Long, LiveHostMetrics> = emptyMap(),
    /** The last [METRIC_HISTORY] samples of each host, oldest first, for the graphs. Kept in memory only. */
    val metricHistory: Map<Long, List<LiveHostMetrics>> = emptyMap(),
    /** Hosts that were asked for metrics and answered or failed, so a missing number is not on its way. */
    val metricsAnswered: Set<Long> = emptySet(),
    val healthSummary: HealthSummary? = null,
    val wolDevices: List<WolDevice> = emptyList(),
    val snippets: List<TermixSnippet> = emptyList(),
    val snippetRun: SnippetRun = SnippetRun.Idle,
    val wolStatus: WolWakeResult? = null,
    val monitoringSnapshot: MonitoringSnapshot = MonitoringSnapshot(),
    val errorMessage: String? = null,
    internal val isDashboardLoading: Boolean = false,
    /** "Check again" on the account page. */
    val accountCheck: AccountCheck? = null,
    /** True while "Sign in again" on the account page runs. */
    val signingInAgain: Boolean = false,
) {
    val lastSnippetOutput: SnippetExecutionResult?
        get() = (snippetRun as? SnippetRun.Answered)?.result

    val isLoading: Boolean
        get() = isDashboardLoading || snippetRun is SnippetRun.Running

    val selectedHost: TermixHost?
        get() = hosts.firstOrNull { it.id == selectedHostId } ?: hosts.firstOrNull()

    val selectedHostMetrics: LiveHostMetrics?
        get() = selectedHost?.let { liveMetrics[it.id] }
}

/** How many samples a graph has room for. */
internal const val METRIC_HISTORY = 40

/** Adds each new sample to [before]. The same sample arrives again whenever a host or an alert changes. */
internal fun metricHistory(
    before: Map<Long, List<LiveHostMetrics>>,
    now: Map<Long, LiveHostMetrics>,
): Map<Long, List<LiveHostMetrics>> = now.mapValues { (hostId, sample) ->
    val samples = before[hostId].orEmpty()
    if (samples.lastOrNull() == sample) samples else (samples + sample).takeLast(METRIC_HISTORY)
}

@Stable
class DashboardViewModel(
    private val authManager: AuthManager,
    private val repository: HomelabRepository,
    private val displayBackendDetector: DisplayBackendDetector,
    private val monitoringRepository: MonitoringRepository? = null,
    private val onSignOut: suspend () -> Unit = {},
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    /** Each window has its own. */
    val snippets = SnippetsState()

    /** Wakes PCs for the stream. What becomes of such a wake is said there and not in [uiState]. */
    val pcWaker: PcWaker = TermixPcWaker(authManager, repository, monitoringRepository)

    private var metricsHeartbeatJob: Job? = null
    private var lastSnippetRunId: Long = 0L
    private var snippetRunJob: Job? = null
    private var signInAgainJob: Job? = null
    private var checkAccountJob: Job? = null

    init {
        // No display probe here: it is binder IPC to UsbManager/DisplayManager, and the ViewModel is built on
        // the main thread. MainActivity.detectDisplayBackend() runs it on a background dispatcher instead.
        observeAuthSession()
        observeHomelabData()
    }

    /**
     * Probes `PackageManager`, `UsbManager` and `DisplayManager`. Callers must not run this on the main thread.
     */
    fun detectDisplayBackend() {
        val backend = displayBackendDetector.detect()
        _uiState.update { it.copy(displayBackend = backend) }
    }

    /** How the last "Sign in again" or "Check again" failed: shown on the Account page, not in the banner too. */
    private var shownByAccount: AuthError? = null

    private fun observeAuthSession() {
        viewModelScope.launch {
            var previous: AuthSessionState? = null
            authManager.sessionState.collect { session ->
                val prior = previous
                val accountChanged = prior != null && isAccountChange(prior, session)
                val signedOut = prior != null && prior.isAuthenticated && !session.isAuthenticated
                previous = session
                if (signedOut) cancelAccountWork()
                if (accountChanged) {
                    forgetSnippetRun()
                    snippets.reset()
                }
                _uiState.update { current ->
                    val accountBusy = current.signingInAgain || current.accountCheck?.running == true
                    val suppressError = accountBusy || session.lastError === shownByAccount
                    current.copy(
                        authState = session,
                        // The account page shows how its own sign-in or check ended.
                        errorMessage = session.lastError?.message?.takeUnless { suppressError } ?: current.errorMessage,
                        accountCheck = if (signedOut) {
                            null
                        } else {
                            current.accountCheck?.after(current.authState.phase, session.phase)
                        },
                        signingInAgain = if (signedOut) false else current.signingInAgain,
                    )
                }
                if (session.isAuthenticated) {
                    // Also runs when the sign-in is renewed.
                    refreshHomelabData(asked = false)
                }
            }
        }
    }

    private fun isAccountChange(previous: AuthSessionState, current: AuthSessionState): Boolean =
        (previous.isAuthenticated && !current.isAuthenticated) ||
            (previous.username != null && current.username != previous.username) ||
            (previous.config.termixBaseUrl != current.config.termixBaseUrl)

    /** The answer of a run belongs to the account that started it. */
    private fun forgetSnippetRun() {
        snippetRunJob?.cancel()
        snippetRunJob = null
        _uiState.update { it.copy(snippetRun = SnippetRun.Idle) }
    }

    private fun observeHomelabData() {
        val monitoringFlow = monitoringRepository?.snapshot ?: flowOf(MonitoringSnapshot())
        viewModelScope.launch {
            combine(
                repository.hosts,
                repository.liveMetricsByHost,
                monitoringFlow,
            ) { rawHosts, rawMetrics, monitoring ->
                val mergedHosts = mergeHostStatuses(rawHosts, monitoring.hostUpByKey)
                val mergedMetrics = mergeHostMetrics(mergedHosts, rawMetrics, monitoring)
                Triple(mergedHosts, mergedMetrics, monitoring)
            }.collect { (mergedHosts, mergedMetrics, monitoring) ->
                _uiState.update { current ->
                    val nextSelected = when {
                        current.selectedHostId != null && mergedHosts.any { it.id == current.selectedHostId } ->
                            current.selectedHostId
                        mergedHosts.isNotEmpty() ->
                            mergedHosts.first().id
                        else -> null
                    }
                    current.copy(
                        hosts = mergedHosts,
                        selectedHostId = nextSelected,
                        liveMetrics = mergedMetrics,
                        metricHistory = metricHistory(current.metricHistory, mergedMetrics),
                        monitoringSnapshot = monitoring,
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.healthSummary.collect { health ->
                _uiState.update { it.copy(healthSummary = health) }
            }
        }
        viewModelScope.launch {
            repository.wolDevices.collect { devices ->
                _uiState.update { it.copy(wolDevices = devices) }
            }
        }
        viewModelScope.launch {
            repository.snippets.collect { snippetList ->
                _uiState.update { it.copy(snippets = snippetList) }
            }
        }
        viewModelScope.launch {
            repository.isLoading.collect { loading ->
                _uiState.update { it.copy(isDashboardLoading = loading) }
            }
        }
        viewModelScope.launch {
            repository.lastError.collect { error ->
                if (error != null) {
                    _uiState.update { it.copy(errorMessage = userFacingErrorMessage(error)) }
                }
            }
        }
    }

    fun signInWithPasskey(config: AuthentikConfig? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isDashboardLoading = true, errorMessage = null) }
            val result = authManager.signInWithPasskey(config)
            _uiState.update { it.copy(isDashboardLoading = false) }
            result.onFailure { error ->
                _uiState.update { it.copy(errorMessage = error.message) }
            }
        }
    }

    private fun cancelAccountWork() {
        signInAgainJob?.cancel()
        checkAccountJob?.cancel()
        shownByAccount = null
    }

    /** "Sign in again" on the account page. The page shows what becomes of it, not the global loading bar. */
    fun signInAgain() {
        if (_uiState.value.signingInAgain) return
        checkAccountJob?.cancel()
        _uiState.update { it.copy(signingInAgain = true, accountCheck = null) }
        signInAgainJob = viewModelScope.launch {
            try {
                runCatching { authManager.signInWithPasskey(null) }
                    .onFailure { if (it is CancellationException) throw it }
                shownByAccount = authManager.sessionState.value.lastError
            } finally {
                _uiState.update { it.copy(signingInAgain = false) }
            }
        }
    }

    /** "Check again" on the account page: renews cookies and checks the terminal key. */
    fun checkAccount() {
        val now = _uiState.value
        if (now.accountCheck?.running == true || now.signingInAgain) return
        val asked = AccountCheck(running = true)
        _uiState.update { it.copy(accountCheck = asked) }
        checkAccountJob = viewModelScope.launch {
            val answer = authManager.checkAccount()
            shownByAccount = authManager.sessionState.value.lastError
            // Another one, or none, when the sign-in changed in between: the answer is about the one before.
            _uiState.update { if (it.accountCheck === asked) it.copy(accountCheck = answer) else it }
        }
    }

    fun silentRefresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isDashboardLoading = true, errorMessage = null) }
            val result = authManager.refreshOutpostCookies(force = true)
            _uiState.update { it.copy(isDashboardLoading = false) }
            result.onFailure { error ->
                _uiState.update { it.copy(errorMessage = error.message) }
            }
        }
    }

    fun onOidcCallbackUri(callbackUri: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isDashboardLoading = true, errorMessage = null) }
            val result = authManager.onOidcCallbackUri(callbackUri)
            _uiState.update { it.copy(isDashboardLoading = false) }
            result.onFailure { error ->
                _uiState.update { it.copy(errorMessage = error.message) }
            }
        }
    }

    fun updateAuthentikConfig(config: AuthentikConfig) {
        viewModelScope.launch {
            runCatching { authManager.updateConfig(config) }.onFailure { error ->
                if (error is CancellationException) throw error
                val why = error.message.orEmpty()
                _uiState.update { it.copy(errorMessage = "The addresses are not saved. $why".trim()) }
            }
        }
    }

    fun selectHost(hostId: Long) {
        _uiState.update { it.copy(selectedHostId = hostId) }
        refreshMetricsForHost(hostId)
    }

    /** [asked]: the user pressed for it, so a host login that went wrong may be tried once more. */
    fun refreshHomelabData(asked: Boolean = true) {
        if (asked) monitoringRepository?.retryLogins()
        viewModelScope.launch {
            _uiState.update { it.copy(isDashboardLoading = true, errorMessage = null) }
            repository.refreshDashboard()
            (_uiState.value.selectedHostId ?: repository.hosts.value.firstOrNull()?.id)?.let { hostId ->
                askForMetrics(hostId)
            }
            monitoringRepository?.refresh(
                hosts = repository.hosts.value,
                wolDevices = repository.wolDevices.value,
            )
            _uiState.update { it.copy(isDashboardLoading = false) }
        }
    }

    /** Asks which hosts are up, without the loading bar: used while waiting for a host to wake. */
    fun refreshHostStatus() {
        viewModelScope.launch {
            repository.refreshDashboard()
            monitoringRepository?.refresh(hosts = repository.hosts.value, wolDevices = repository.wolDevices.value)
        }
    }

    fun refreshMetricsForHost(hostId: Long) {
        viewModelScope.launch { askForMetrics(hostId) }
    }

    private suspend fun askForMetrics(hostId: Long) {
        repository.refreshHostLiveMetrics(hostId)
        _uiState.update { it.copy(metricsAnswered = it.metricsAnswered + hostId) }
    }

    /**
     * Triggers dynamic Wake-on-LAN for a host.
     * Runtime resolution looks up the host's MAC (Termix WoL device or HELIX_WOL_MAC profile) or hostname dynamically.
     */
    fun wakeHost(host: TermixHost) {
        viewModelScope.launch {
            _uiState.update { it.copy(isDashboardLoading = true, errorMessage = null, wolStatus = null) }
            val targetMac = host.macAddress ?: host.effectiveHomelabProfile?.wolMacAddress
            val result = repository.wakeDevice(
                macAddress = targetMac,
                hostName = host.displayName,
                hostId = host.id
            )
            _uiState.update { it.copy(isDashboardLoading = false) }
            result.fold(
                onSuccess = { wakeResult ->
                    _uiState.update { it.copy(wolStatus = wakeResult) }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            errorMessage = "WOL failed: ${error.message}",
                            wolStatus = WolWakeResult(
                                hostId = host.id,
                                deviceName = host.displayName,
                                message = error.message,
                            ),
                        )
                    }
                }
            )
        }
    }

    /** Wakes the configured quick-wake workstation (HELIX_WOL_HOST / HELIX_WOL_MAC). */
    fun wakeDefaultHost() {
        if (HomelabDefaults.WOL_HOST.isBlank() && HomelabDefaults.WOL_MAC.isBlank()) {
            _uiState.update { it.copy(errorMessage = "No Wake-on-LAN host configured") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isDashboardLoading = true, errorMessage = null, wolStatus = null) }
            val result = repository.wakeDevice(
                macAddress = HomelabDefaults.WOL_MAC.takeIf { it.isNotBlank() },
                hostName = HomelabDefaults.WOL_HOST.takeIf { it.isNotBlank() }
            )
            _uiState.update { it.copy(isDashboardLoading = false) }
            result.fold(
                onSuccess = { wakeResult ->
                    _uiState.update { it.copy(wolStatus = wakeResult) }
                },
                onFailure = { error ->
                    _uiState.update { it.copy(errorMessage = "Failed to wake ${HomelabDefaults.WOL_HOST.ifBlank { "host" }}: ${error.message}") }
                }
            )
        }
    }

    /** Whoever calls this names the host, and it is the one that somebody saw. Only one run at a time. */
    fun executeSnippet(snippetId: Long, hostId: Long) {
        if (_uiState.value.snippetRun is SnippetRun.Running) return
        val running = SnippetRun.Running(id = ++lastSnippetRunId, snippetId = snippetId, hostId = hostId)
        _uiState.update { it.copy(snippetRun = running, errorMessage = null) }
        snippetRunJob = viewModelScope.launch {
            val result = runCatching {
                repository.executeSnippet(snippetId = snippetId, hostId = hostId)
            }.fold(
                onSuccess = { it },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    Result.failure(error)
                },
            )
            finishSnippetRun(running, result)
        }
    }

    private fun finishSnippetRun(running: SnippetRun.Running, result: Result<SnippetExecutionResult>) {
        _uiState.update { current ->
            if (current.snippetRun != running) {
                current
            } else {
                result.fold(
                    onSuccess = { execResult ->
                        // Termix does not always say what ran and where, but Helix asked for it.
                        val named = execResult.copy(
                            snippetId = execResult.snippetId ?: running.snippetId,
                            hostId = execResult.hostId ?: running.hostId,
                        )
                        current.copy(snippetRun = SnippetRun.Answered(running.id, named))
                    },
                    onFailure = { error ->
                        val reason = "Snippet execution failed: ${error.message}"
                        current.copy(
                            snippetRun = SnippetRun.Failed(running.id, running.snippetId, running.hostId, reason),
                        )
                    },
                )
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun clearWolStatus() {
        _uiState.update { it.copy(wolStatus = null) }
    }

    /** Takes away how the last run ended. One that still runs stays. */
    fun clearSnippetOutput() {
        _uiState.update { if (it.snippetRun is SnippetRun.Running) it else it.copy(snippetRun = SnippetRun.Idle) }
    }

    /**
     * The login and the signed-in data go first: the teardown in [onSignOut] can take seconds. Once started, sign out
     * finishes even if this ViewModel is cleared.
     */
    fun signOut() {
        forgetSnippetRun()
        cancelAccountWork()
        _uiState.update { it.copy(signingInAgain = false, accountCheck = null) }
        viewModelScope.launch {
            withContext(NonCancellable) {
                try {
                    authManager.signOut()
                    repository.clearData()
                    monitoringRepository?.clearData()
                    snippets.reset()
                    _uiState.update {
                        DashboardUiState(
                            displayBackend = it.displayBackend,
                            authState = it.authState.copy(isAuthenticated = false)
                        )
                    }
                } finally {
                    onSignOut()
                }
            }
        }
    }

    private fun mergeHostStatuses(
        hosts: List<TermixHost>,
        hostUpByKey: Map<String, Boolean>,
    ): List<TermixHost> {
        if (hostUpByKey.isEmpty()) return hosts
        return hosts.map { host ->
            val key = HostKeyMatcher.canonicalKeyForHost(host)
            val isUp = hostUpByKey[key] ?: return@map host
            val resolved = when {
                host.status == HostStatus.UNKNOWN -> if (isUp) HostStatus.ONLINE else HostStatus.OFFLINE
                host.status == HostStatus.OFFLINE && isUp -> HostStatus.ONLINE
                else -> host.status
            }
            if (resolved != host.status) host.copy(status = resolved) else host
        }
    }

    private fun mergeHostMetrics(
        hosts: List<TermixHost>,
        rawMetrics: Map<Long, LiveHostMetrics>,
        monitoring: MonitoringSnapshot,
    ): Map<Long, LiveHostMetrics> {
        if (monitoring.hostMetricsByKey.isEmpty()) return rawMetrics
        val merged = rawMetrics.toMutableMap()
        for (host in hosts) {
            val key = HostKeyMatcher.canonicalKeyForHost(host)
            val prom: PrometheusHostMetrics = monitoring.hostMetricsByKey[key] ?: continue
            val existing = merged[host.id]
            val promGpus = if (
                prom.gpuUtilizationPercent != null ||
                prom.gpuTemperatureCelsius != null ||
                prom.gpuMemoryUsedBytes != null ||
                prom.gpuMemoryTotalBytes != null ||
                prom.gpuPowerWatts != null
            ) {
                listOf(
                    GpuMetrics(
                        index = 0,
                        name = "NVIDIA GPU",
                        utilizationPercent = prom.gpuUtilizationPercent,
                        memoryUsedBytes = prom.gpuMemoryUsedBytes,
                        memoryTotalBytes = prom.gpuMemoryTotalBytes,
                        temperatureCelsius = prom.gpuTemperatureCelsius,
                        powerWatts = prom.gpuPowerWatts,
                    ),
                )
            } else {
                emptyList()
            }

            val base = existing ?: LiveHostMetrics(
                hostId = host.id,
                hostName = host.displayName,
            )
            // Termix's /proc probe yields memoryTotalBytes=0L, cpu=0.0, uptime=0L on non-Linux hosts (Windows/ESXi).
            val hasValidTermixSample = base.memoryTotalBytes == null || base.memoryTotalBytes > 0L
            val hasValidTermixMemory = base.memoryTotalBytes != null && base.memoryTotalBytes > 0L
            val hasValidTermixDisk = base.diskTotalBytes != null && base.diskTotalBytes > 0L

            merged[host.id] = base.copy(
                cpuPercent = if (hasValidTermixSample) (base.cpuPercent ?: prom.cpuPercent) else (prom.cpuPercent ?: base.cpuPercent),
                memoryPercent = if (hasValidTermixSample) (base.memoryPercent ?: prom.memoryPercent) else (prom.memoryPercent ?: base.memoryPercent),
                memoryUsedBytes = if (hasValidTermixMemory) (base.memoryUsedBytes ?: prom.memoryUsedBytes) else prom.memoryUsedBytes,
                memoryTotalBytes = if (hasValidTermixMemory) base.memoryTotalBytes else prom.memoryTotalBytes,
                diskPercent = if (hasValidTermixDisk || base.diskTotalBytes == null) (base.diskPercent ?: prom.diskPercent) else (prom.diskPercent ?: base.diskPercent),
                diskUsedBytes = if (hasValidTermixDisk) (base.diskUsedBytes ?: prom.diskUsedBytes) else prom.diskUsedBytes,
                diskTotalBytes = if (hasValidTermixDisk) base.diskTotalBytes else prom.diskTotalBytes,
                networkRxBytesPerSec = if (hasValidTermixSample) (base.networkRxBytesPerSec ?: prom.networkRxBytesPerSec) else (prom.networkRxBytesPerSec ?: base.networkRxBytesPerSec),
                networkTxBytesPerSec = if (hasValidTermixSample) (base.networkTxBytesPerSec ?: prom.networkTxBytesPerSec) else (prom.networkTxBytesPerSec ?: base.networkTxBytesPerSec),
                uptimeSeconds = if (hasValidTermixSample) (base.uptimeSeconds?.takeIf { it > 0L } ?: prom.uptimeSeconds ?: base.uptimeSeconds) else (prom.uptimeSeconds ?: base.uptimeSeconds),
                gpus = base.gpus.takeIf { it.isNotEmpty() } ?: promGpus,
                collectedAtEpochMs = base.collectedAtEpochMs ?: monitoring.lastUpdatedEpochMs,
            )
        }
        return merged
    }

    companion object {
        fun provideFactory(
            authManager: AuthManager,
            repository: HomelabRepository,
            displayBackendDetector: DisplayBackendDetector,
            monitoringRepository: MonitoringRepository? = null,
            onSignOut: suspend () -> Unit,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return DashboardViewModel(
                    authManager = authManager,
                    repository = repository,
                    displayBackendDetector = displayBackendDetector,
                    monitoringRepository = monitoringRepository,
                    onSignOut = onSignOut,
                ) as T
            }
        }
    }
}
