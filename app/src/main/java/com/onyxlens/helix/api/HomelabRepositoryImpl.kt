package com.onyxlens.helix.api

import com.onyxlens.helix.core.api.ClearFence
import com.onyxlens.helix.core.api.HomelabRepository
import com.onyxlens.helix.core.api.TermixApi
import com.onyxlens.helix.core.api.WsTicket
import com.onyxlens.helix.core.model.HealthSummary
import com.onyxlens.helix.core.model.HomelabDefaults
import com.onyxlens.helix.core.model.HostHealthItem
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.MetricsCollectionStatus
import com.onyxlens.helix.core.model.MetricsSummary
import com.onyxlens.helix.core.model.SnippetExecutionRequest
import com.onyxlens.helix.core.model.SnippetExecutionResult
import com.onyxlens.helix.core.model.SnippetSecretResolveRequest
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.model.WolWakeResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import java.time.Instant

/**
 * Production implementation of [HomelabRepository] backed by [TermixApi].
 *
 * Exposes reactive state for hosts, live metrics, WOL devices, snippets, and loading/error states.
 * Dynamically resolves Wake-on-LAN targets at runtime without static IDs.
 */
class HomelabRepositoryImpl(
    private val api: TermixApi,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : HomelabRepository {

    private companion object {
        // Termix samples metrics every 30 s and runs health checks every 300 s by default.
        const val METRICS_MAX_AGE_MS = 5 * 60_000L
        const val HEALTH_MAX_AGE_MS = 15 * 60_000L
    }

    private val _hosts = MutableStateFlow<List<TermixHost>>(emptyList())
    override val hosts: StateFlow<List<TermixHost>> = _hosts.asStateFlow()

    private val _metricsSummary = MutableStateFlow<MetricsSummary?>(null)
    override val metricsSummary: StateFlow<MetricsSummary?> = _metricsSummary.asStateFlow()

    private val _healthSummary = MutableStateFlow<HealthSummary?>(null)
    override val healthSummary: StateFlow<HealthSummary?> = _healthSummary.asStateFlow()

    private val _liveMetricsByHost = MutableStateFlow<Map<Long, LiveHostMetrics>>(emptyMap())
    override val liveMetricsByHost: StateFlow<Map<Long, LiveHostMetrics>> = _liveMetricsByHost.asStateFlow()

    private val _wolDevices = MutableStateFlow<List<WolDevice>>(emptyList())
    override val wolDevices: StateFlow<List<WolDevice>> = _wolDevices.asStateFlow()

    private val _snippets = MutableStateFlow<List<TermixSnippet>>(emptyList())
    override val snippets: StateFlow<List<TermixSnippet>> = _snippets.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    override val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _lastError = MutableStateFlow<TermixApiException?>(null)
    override val lastError: StateFlow<TermixApiException?> = _lastError.asStateFlow()

    private val fence = ClearFence()

    /** Runs a request on [ioDispatcher] with the [ClearFence] mark taken when it was made. */
    private suspend fun <T> request(block: suspend CoroutineScope.(startedAt: Int) -> T): T {
        val startedAt = fence.mark()
        return withContext(ioDispatcher) { block(startedAt) }
    }

    private fun <T> succeed(startedAt: Int, value: T, write: () -> Unit = {}): Result<T> =
        fence.publish(startedAt) {
            write()
            _lastError.value = null
            Result.success(value)
        }

    private fun <T> fail(startedAt: Int, t: Throwable): Result<T> = fence.publish(startedAt) {
        if (t is CancellationException) throw t
        val apiEx = toTermixApiException(t)
        _lastError.value = apiEx
        Result.failure(apiEx)
    }

    /** For a call whose caller shows the failure itself. In [lastError] as well, it would be on the screen twice. */
    private fun <T> failToCaller(startedAt: Int, t: Throwable): Result<T> = fence.publish(startedAt) {
        if (t is CancellationException) throw t
        Result.failure(toTermixApiException(t))
    }

    override suspend fun refreshDashboard(): Result<Unit> = request { startedAt ->
        _isLoading.value = true
        try {
            coroutineScope {
                val hostsDeferred = async { runCatching { api.getHosts() } }
                val metricsDeferred = async { runCatching { api.getMetricsSummary() } }
                val healthDeferred = async { runCatching { api.getHealthSummary() } }
                val wolDeferred = async { runCatching { api.getWolDevices() } }
                val snippetsDeferred = async { runCatching { api.getSnippets() } }

                val hostsRes = hostsDeferred.await()
                val metricsRes = metricsDeferred.await()
                val healthRes = healthDeferred.await()
                val wolRes = wolDeferred.await()
                val snippetsRes = snippetsDeferred.await()

                fence.publish(startedAt) {
                    metricsRes.getOrNull()?.let { _metricsSummary.value = it }
                    val healthSummary = storeHealthSummary(healthRes.getOrNull())
                    wolRes.getOrNull()?.let { _wolDevices.value = it }
                    snippetsRes.getOrNull()?.let { _snippets.value = it }

                    hostsRes.getOrNull()?.let { rawHosts ->
                        val healthMap = healthSummary?.hosts?.associateBy { it.hostId } ?: emptyMap()
                        val enriched = rawHosts.map { host ->
                            val resolvedStatus = resolveHostStatus(host, healthMap[host.id])
                            host.copy(
                                homelabProfile = host.effectiveHomelabProfile,
                                status = resolvedStatus,
                            )
                        }
                        _hosts.value = enriched
                    }

                    val primaryException = hostsRes.exceptionOrNull()
                        ?: metricsRes.exceptionOrNull()
                        ?: healthRes.exceptionOrNull()
                        ?: wolRes.exceptionOrNull()
                        ?: snippetsRes.exceptionOrNull()

                    if (primaryException != null) {
                        val apiEx = toTermixApiException(primaryException)
                        _lastError.value = apiEx
                        if (hostsRes.isFailure) {
                            Result.failure(apiEx)
                        } else {
                            Result.success(Unit)
                        }
                    } else {
                        _lastError.value = null
                        Result.success(Unit)
                    }
                }
            }
        } catch (t: Throwable) {
            fail(startedAt, t)
        } finally {
            _isLoading.value = false
        }
    }

    /**
     * Health checks win when the host has dashboard checks. Otherwise a fresh sample from the
     * host-metrics poller (it SSHes to the host) means the host is reachable, so it counts as online.
     * Termix keeps the last sample after a host powers off, so old ones are ignored.
     */
    private fun resolveHostStatus(host: TermixHost, health: HostHealthItem?): HostStatus {
        health?.resolvedStatus?.takeIf { it != HostStatus.UNKNOWN }?.let { return it }
        if (host.status != HostStatus.UNKNOWN) return host.status
        val sampled = _metricsSummary.value?.hosts?.any {
            it.hostId == host.id && it.cpuPercent != null && isCurrent(it.lastChecked, METRICS_MAX_AGE_MS)
        } == true
        return if (sampled) HostStatus.ONLINE else HostStatus.UNKNOWN
    }

    /** A failed fetch keeps the last summary, which ages like any other. Returns only a fetched one. */
    private fun storeHealthSummary(fetched: HealthSummary?): HealthSummary? {
        val current = fetched?.withoutStaleReadings()
        (current ?: _healthSummary.value?.withoutStaleReadings())?.let { _healthSummary.value = it }
        return current
    }

    /** Termix keeps the last stored check result when a host can no longer be reached. */
    private fun HealthSummary.withoutStaleReadings(): HealthSummary = copy(
        hosts = hosts.filter { item ->
            isCurrent(item.checks.mapNotNull { it.ts }.maxOrNull(), HEALTH_MAX_AGE_MS)
        },
    )

    /** A reading without a readable time counts as current. */
    private fun isCurrent(time: String?, maxAgeMs: Long): Boolean {
        // Metrics samples are ISO-8601. Stored check results are `YYYY-MM-DD HH:MM:SS` in UTC.
        val iso = time?.let { if (' ' in it) "${it.replace(' ', 'T')}Z" else it }
        val readAt = iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return true
        return nowMs() - readAt <= maxAgeMs
    }

    override suspend fun refreshHosts(): Result<List<TermixHost>> = request { startedAt ->
        try {
            val raw = api.getHosts()
            val healthMap = _healthSummary.value?.withoutStaleReadings()?.hosts?.associateBy { it.hostId } ?: emptyMap()
            val enriched = raw.map { host ->
                val status = resolveHostStatus(host, healthMap[host.id])
                host.copy(
                    homelabProfile = host.effectiveHomelabProfile,
                    status = status,
                )
            }
            succeed(startedAt, enriched) { _hosts.value = enriched }
        } catch (t: Throwable) {
            fail(startedAt, t)
        }
    }

    override suspend fun refreshHostLiveMetrics(
        hostId: Long,
        ensureStarted: Boolean,
    ): Result<LiveHostMetrics> = request { startedAt ->
        try {
            if (ensureStarted) {
                try {
                    api.startHostMetrics(hostId)
                } catch (_: Exception) {
                    // Host metrics manager might already be active; continue fetching
                }
            }
            val raw = api.getLiveHostMetrics(hostId)
            // The live sample has no disk figure; the poller's summary does.
            val live = if (raw.diskPercent == null) {
                val summary = _metricsSummary.value?.hosts?.firstOrNull { it.hostId == hostId }
                raw.copy(diskPercent = summary?.diskPercent)
            } else {
                raw
            }
            succeed(startedAt, live) { _liveMetricsByHost.update { it + (hostId to live) } }
        } catch (t: Throwable) {
            fail(startedAt, t)
        }
    }

    override suspend fun heartbeatHostMetrics(hostId: Long): Result<MetricsCollectionStatus> =
        request { startedAt ->
            try {
                val status = api.heartbeatHostMetrics(hostId)
                succeed(startedAt, status)
            } catch (t: Throwable) {
                fail(startedAt, t)
            }
        }

    override suspend fun refreshWolDevices(): Result<List<WolDevice>> = request { startedAt ->
        try {
            val devices = api.getWolDevices()
            succeed(startedAt, devices) { _wolDevices.value = devices }
        } catch (t: Throwable) {
            fail(startedAt, t)
        }
    }

    /**
     * Resolves target WOL device dynamically from `/plugin-api/wake-on-lan/devices` at runtime
     * by MAC (normalized), hostname, or hostId. Never relies on hardcoded static IDs.
     *
     * Calls `/plugin-api/wake-on-lan/devices/{hostId}/wake`, falling back to `/host/{id}/wake`.
     */
    override suspend fun wakeDevice(
        macAddress: String?,
        hostName: String?,
        hostId: Long?,
    ): Result<WolWakeResult> = request { startedAt ->
        try {
            val fetched = try {
                api.getWolDevices()
            } catch (_: Exception) {
                null
            }
            val devices = fence.publish(startedAt) {
                fetched?.let { _wolDevices.value = it }
                _wolDevices.value
            }

            val targetMac = macAddress ?: HomelabDefaults.profileFor(hostName)?.wolMacAddress

            val matchedDevice = devices.firstOrNull { device ->
                device.matches(
                    mac = targetMac,
                    targetHostName = hostName,
                    targetHostId = hostId,
                )
            }

            val targetWakeId = matchedDevice?.effectiveHostId ?: hostId
                ?: throw TermixApiException.HttpError(
                    httpStatus = 404,
                    errorCode = "WOL_DEVICE_NOT_FOUND",
                    message = "No WOL device found matching MAC='$macAddress', hostName='$hostName', hostId=$hostId at runtime",
                )

            val wakeResult = try {
                api.wakeWolDevice(targetWakeId)
            } catch (e: TermixApiException.HttpError) {
                if (e.httpStatus == 404) {
                    api.wakeHost(targetWakeId)
                } else {
                    throw e
                }
            }

            val result = wakeResult.copy(
                deviceId = matchedDevice?.id ?: wakeResult.deviceId,
                hostId = targetWakeId,
                deviceName = matchedDevice?.name ?: hostName ?: wakeResult.deviceName,
                macAddress = matchedDevice?.macAddress ?: targetMac ?: wakeResult.macAddress,
            )
            succeed(startedAt, result)
        } catch (t: Throwable) {
            failToCaller(startedAt, t)
        }
    }

    override suspend fun refreshSnippets(): Result<List<TermixSnippet>> = request { startedAt ->
        try {
            val list = api.getSnippets()
            succeed(startedAt, list) { _snippets.value = list }
        } catch (t: Throwable) {
            fail(startedAt, t)
        }
    }

    override suspend fun executeSnippet(
        snippetId: Long,
        hostId: Long,
        resolveSecretsFirst: Boolean,
    ): Result<SnippetExecutionResult> = request { startedAt ->
        try {
            val secrets = if (resolveSecretsFirst) {
                try {
                    val secretResult = api.resolveSnippetSecrets(
                        SnippetSecretResolveRequest(snippetId = snippetId, hostId = hostId)
                    )
                    secretResult.secrets
                } catch (_: Exception) {
                    emptyMap()
                }
            } else {
                emptyMap()
            }

            val request = SnippetExecutionRequest(
                snippetId = snippetId,
                hostId = hostId,
                resolvedSecrets = secrets,
            )
            val result = api.executeSnippet(request)
            succeed(startedAt, result)
        } catch (t: Throwable) {
            failToCaller(startedAt, t)
        }
    }

    override suspend fun createWsTicket(): Result<WsTicket> = request { startedAt ->
        try {
            val ticket = api.createWsTicket()
            succeed(startedAt, ticket)
        } catch (t: Throwable) {
            fail(startedAt, t)
        }
    }

    override fun clearData() = fence.clear {
        _hosts.value = emptyList()
        _metricsSummary.value = null
        _healthSummary.value = null
        _liveMetricsByHost.value = emptyMap()
        _wolDevices.value = emptyList()
        _snippets.value = emptyList()
        _isLoading.value = false
        _lastError.value = null
    }

    private fun toTermixApiException(throwable: Throwable): TermixApiException {
        return when (throwable) {
            is TermixApiException -> throwable
            is java.io.IOException -> termixNetworkError(throwable)
            is kotlinx.serialization.SerializationException -> TermixApiException.ParseError(
                message = "Termix sent a reply Helix could not read",
                cause = throwable,
            )
            else -> TermixApiException.HttpError(
                httpStatus = -1,
                message = throwable.message ?: "Unexpected error",
            )
        }
    }
}
