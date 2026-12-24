package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.PrometheusHostMetrics
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.monitoring.MonitoringRepository
import com.onyxlens.helix.monitoring.HostKeyMatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

@Immutable
data class FirstSeen(val source: AlertSource, val atMs: Long)

/** Three checks of a screen that shows alerts. */
private const val LONGEST_GAP_MS = 90_000L

@Immutable
data class MonitoringUiState(
    val snapshot: MonitoringSnapshot = MonitoringSnapshot(),
    val isLoading: Boolean = false,
    /** For each alert id since when it can be there. An alert that went away starts anew. */
    private val firstSeen: Map<String, FirstSeen> = emptyMap(),
) {
    private val deduplicatedAlerts: List<MonitoringAlert>
        get() = snapshot.alerts
            .asSequence()
            .sortedWith(
                compareBy<MonitoringAlert> { severityRank(it.severity) }
                    .thenByDescending { it.triggeredAtEpochMs ?: 0L }
                    .thenBy { it.title.lowercase(Locale.US) },
            )
            .distinctBy { it.id }
            .toList()

    /** What is wrong now. */
    val openAlerts: List<MonitoringAlert>
        get() = deduplicatedAlerts.filter { it.source != AlertSource.DIUN }

    /** Newer images: worth knowing, but nothing is wrong, so they are not in the count. */
    val imageUpdates: List<MonitoringAlert>
        get() = deduplicatedAlerts.filter { it.source == AlertSource.DIUN }

    val activeAlertCount: Int
        get() = openAlerts.size

    val hasCriticalAlerts: Boolean
        get() = openAlerts.any { it.severity == AlertSeverity.CRITICAL }

    /** False until the first check of this session is done. */
    val hasLoaded: Boolean
        get() = snapshot.lastUpdatedEpochMs != null

    val sourceErrors: Map<AlertSource, String>
        get() = snapshot.sourceErrors

    val sourcesSetUp: List<AlertSource>
        get() = AlertSource.entries - snapshot.sourcesNotSetUp

    /** The ones that can say that something is wrong. Diun only knows about newer images. */
    val watchersSetUp: List<AlertSource>
        get() = sourcesSetUp - AlertSource.DIUN

    internal fun after(next: MonitoringSnapshot): MonitoringUiState {
        val now = next.lastUpdatedEpochMs ?: return copy(snapshot = next, firstSeen = emptyMap())
        val before = snapshot.lastUpdatedEpochMs ?: 0L
        // After a pause nobody knows whether an alert was there all the time, so it counts as a new one.
        val known = if (now - before <= LONGEST_GAP_MS) firstSeen else emptyMap()
        // A new one began after the check before this one, not at this one: a start may have failed in between.
        val earliest = maxOf(before, now - LONGEST_GAP_MS)
        val open = next.alerts.associate { it.id to (known[it.id] ?: FirstSeen(it.source, earliest)) }
        // A source that did not answer does not say that its own alerts are over.
        return copy(snapshot = next, firstSeen = known.filterValues { it.source in next.sourceErrors } + open)
    }

    /** The earliest time that this outage can have begun, in epoch ms. */
    fun openSince(alertId: String): Long? = firstSeen[alertId]?.atMs

    fun metricsForHost(host: TermixHost): PrometheusHostMetrics? =
        snapshot.hostMetricsByKey[HostKeyMatcher.canonicalKeyForHost(host)]

    private fun severityRank(severity: AlertSeverity): Int = when (severity) {
        AlertSeverity.CRITICAL -> 0
        AlertSeverity.WARNING -> 1
        AlertSeverity.INFO -> 2
    }
}

@Stable
class MonitoringViewModel(
    private val monitoringRepository: MonitoringRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        MonitoringUiState(
            snapshot = monitoringRepository.snapshot.value,
            isLoading = monitoringRepository.isLoading.value,
        ),
    )
    val uiState: StateFlow<MonitoringUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            monitoringRepository.snapshot.collect { snap ->
                _uiState.update { it.after(snap) }
            }
        }
        viewModelScope.launch {
            monitoringRepository.isLoading.collect { loading ->
                _uiState.update { it.copy(isLoading = loading) }
            }
        }
    }

    /** Only for a press, see [MonitoringRepository.retryLogins]. */
    fun retryLogins() = monitoringRepository.retryLogins()

    fun refresh(
        hosts: List<TermixHost>,
        wolDevices: List<WolDevice> = emptyList(),
    ) {
        viewModelScope.launch {
            monitoringRepository.refresh(hosts = hosts, wolDevices = wolDevices)
        }
    }

    companion object {
        /**
         * Resolves a [MonitoringAlert] to a configured [TermixHost] for tap-to-open-SSH-terminal:
         * 1. Exact `alert.targetHostId` match
         * 2. Canonical alias match on `alert.targetHostName` (from the HELIX_HOST_ALIASES table)
         * 3. Canonical alias match on `alert.instance`
         */
        fun resolveAlertTargetHost(
            alert: MonitoringAlert,
            hosts: List<TermixHost>,
        ): TermixHost? {
            alert.targetHostId?.let { targetId ->
                hosts.firstOrNull { it.id == targetId }?.let { return it }
            }
            HostKeyMatcher.findMatchingHost(hosts, alert.targetHostName)?.let { return it }
            HostKeyMatcher.findMatchingHost(hosts, alert.instance)?.let { return it }
            return null
        }

        fun provideFactory(
            monitoringRepository: MonitoringRepository,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return MonitoringViewModel(monitoringRepository) as T
            }
        }
    }
}
