package com.onyxlens.helix.monitoring

import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.MonitoringAlert

private const val KUMA_DOWN = 0
private const val KUMA_UP = 1
private const val KUMA_PENDING = 2
private const val KUMA_MAINTENANCE = 3

/** What Uptime Kuma exports as `monitor_status`. */
private enum class KumaStatus(val code: Int?, val label: String, val says: String, val severity: AlertSeverity) {
    DOWN(KUMA_DOWN, "down", "is down", AlertSeverity.CRITICAL),
    PENDING(KUMA_PENDING, "pending", "is pending", AlertSeverity.WARNING),
    MAINTENANCE(KUMA_MAINTENANCE, "maintenance", "is in maintenance", AlertSeverity.WARNING),
    OTHER(null, "degraded", "is degraded", AlertSeverity.WARNING),
    ;

    companion object {
        /** Null for a monitor that is up. */
        fun of(value: Int): KumaStatus? =
            if (value == KUMA_UP) null else entries.firstOrNull { it.code == value } ?: OTHER
    }
}

/** An alert for each monitor that is not up. A group only repeats what its monitors say. */
internal fun kumaAlerts(samples: List<PrometheusVectorSample>): List<MonitoringAlert> = samples.mapNotNull { sample ->
    val status = KumaStatus.of(sample.value.toInt())
    val type = sample.label("monitor_type")
    if (status == null || type.equals("group", ignoreCase = true)) null else kumaAlert(sample, status, type)
}

private fun kumaAlert(sample: PrometheusVectorSample, status: KumaStatus, type: String?): MonitoringAlert {
    val hostname = sample.label("monitor_hostname")
    val url = sample.label("monitor_url")
    val name = sample.label("monitor_name") ?: url ?: "An Uptime Kuma monitor"
    val id = sample.label("monitor_id") ?: name
    val digest = HostKeyMatcher.stableLabelsDigest(sample.metric)
    return MonitoringAlert(
        id = "kuma:$id:${hostname ?: url.orEmpty()}:$digest:${status.label}",
        source = AlertSource.UPTIME_KUMA,
        severity = status.severity,
        title = "$name ${status.says}",
        summary = url ?: hostname ?: type.orEmpty(),
        targetHostName = HostKeyMatcher.inferTargetHostFromKuma(
            monitorHostname = hostname,
            monitorName = name,
            monitorUrl = url,
        ),
        instance = hostname ?: url,
        // The sample says when Prometheus last looked, not since when the monitor is down.
        triggeredAtEpochMs = null,
        state = status.label,
    )
}

/** Uptime Kuma fills what a monitor does not have with "null", and the address of a ping with "https://". */
private fun PrometheusVectorSample.label(name: String): String? =
    metric[name]?.takeUnless { it.isBlank() || it == "null" || it == "https://" }
