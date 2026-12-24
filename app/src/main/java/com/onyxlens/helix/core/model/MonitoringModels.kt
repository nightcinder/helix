package com.onyxlens.helix.core.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
enum class AlertSource {
    GRAFANA,
    UPTIME_KUMA,
    DIUN,
    PROMETHEUS,
}

@Serializable
enum class AlertSeverity {
    CRITICAL,
    WARNING,
    INFO,
}

@Immutable
@Serializable
data class MonitoringAlert(
    val id: String,
    val source: AlertSource,
    val severity: AlertSeverity,
    val title: String,
    val summary: String,
    val targetHostName: String? = null,
    val targetHostId: Long? = null,
    val instance: String? = null,
    val triggeredAtEpochMs: Long? = null,
    val state: String = "firing",
)

@Serializable
data class PrometheusHostMetrics(
    val hostKey: String,
    val instanceLabel: String,
    val isUp: Boolean? = null,
    val cpuPercent: Double? = null,
    val memoryPercent: Double? = null,
    val memoryUsedBytes: Long? = null,
    val memoryTotalBytes: Long? = null,
    val diskPercent: Double? = null,
    val diskUsedBytes: Long? = null,
    val diskTotalBytes: Long? = null,
    val networkRxBytesPerSec: Long? = null,
    val networkTxBytesPerSec: Long? = null,
    val uptimeSeconds: Long? = null,
    val gpuUtilizationPercent: Double? = null,
    val gpuTemperatureCelsius: Double? = null,
    val gpuMemoryUsedBytes: Long? = null,
    val gpuMemoryTotalBytes: Long? = null,
    val gpuPowerWatts: Double? = null,
    val sourceJob: String = "",
)

@Immutable
@Serializable
data class MonitoringSnapshot(
    val alerts: List<MonitoringAlert> = emptyList(),
    val hostMetricsByKey: Map<String, PrometheusHostMetrics> = emptyMap(),
    val hostUpByKey: Map<String, Boolean> = emptyMap(),
    /** Why a source did not answer, or not in full. Some or all of its alerts are missing from [alerts]. */
    val sourceErrors: Map<AlertSource, String> = emptyMap(),
    /** The ones in [sourceErrors] that did answer, but not in full. */
    val sourcesInPart: Set<AlertSource> = emptySet(),
    /** Sources this build or person has no server for. They neither answered nor failed. */
    val sourcesNotSetUp: Set<AlertSource> = emptySet(),
    val lastUpdatedEpochMs: Long? = null,
)

class MonitoringSourceException(
    val source: AlertSource,
    override val message: String,
    val httpStatus: Int? = null,
    /** There is nothing to ask, so nothing is wrong. */
    val notSetUp: Boolean = false,
    cause: Throwable? = null,
) : Exception(message, cause)
