package com.onyxlens.helix.testmode

import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.monitoring.HostKeyMatcher

/** Deterministic fake homelab for test mode. Addresses use the 192.0.2.0/24 documentation range. */
object TestFixtures {
    const val NOW = FakeAuthManager.FIXED_NOW

    val hosts: List<TermixHost> = listOf(
        TermixHost(
            id = 1, name = "core", ip = "192.0.2.10", username = "admin", folder = "Homelab",
            tags = listOf("docker"), pin = true, os = "linux", distro = "debian",
            enableFileManager = true, status = HostStatus.ONLINE,
        ),
        TermixHost(
            id = 2, name = "nas", ip = "192.0.2.11", username = "admin", folder = "Homelab",
            os = "linux", enableFileManager = true, status = HostStatus.ONLINE,
        ),
        TermixHost(
            id = 3, name = "desktop", ip = "192.0.2.20", username = "admin", folder = "Workstations",
            os = "windows", macAddress = "02:00:00:00:00:20", status = HostStatus.SLEEPING,
        ),
        TermixHost(
            id = 4, name = "edge", ip = "192.0.2.30", username = "admin", folder = "Workstations",
            os = "linux", status = HostStatus.OFFLINE,
        ),
        // Up, but with Docker and live metrics turned off in Termix.
        TermixHost(
            id = 5, name = "lab", ip = "192.0.2.40", username = "admin", folder = "Homelab",
            os = "linux", enableFileManager = true, status = HostStatus.ONLINE,
        ),
    )

    val hostsWithMetrics: Set<Long> = setOf(1, 2, 3, 4)

    val wolDevices: List<WolDevice> = listOf(
        WolDevice(id = 3, hostId = 3, name = "desktop", macAddress = "02:00:00:00:00:20", ip = "192.0.2.20"),
    )

    val snippets: List<TermixSnippet> = listOf(
        TermixSnippet(id = 1, name = "disk usage", command = "df -h", hostIds = listOf(1, 2)),
        TermixSnippet(id = 2, name = "uptime", command = "uptime"),
    )

    fun liveMetrics(hostId: Long): LiveHostMetrics {
        val base = 10.0 * hostId
        return LiveHostMetrics(
            hostId = hostId,
            hostName = hosts.firstOrNull { it.id == hostId }?.name,
            cpuPercent = 12.0 + base,
            cpuCores = 8,
            loadAverage = listOf(0.4, 0.3, 0.2),
            memoryPercent = 30.0 + base,
            memoryUsedBytes = 4L shl 30,
            memoryTotalBytes = 16L shl 30,
            diskPercent = 40.0 + base,
            diskUsedBytes = 200L shl 30,
            diskTotalBytes = 500L shl 30,
            networkRxBytesPerSec = 120_000,
            networkTxBytesPerSec = 45_000,
            uptimeSeconds = 86_400L * (hostId + 1),
            osName = "Linux",
            collectedAtEpochMs = NOW,
        )
    }

    /** In the shape the real sources give them: Uptime Kuma without a start, Diun without a host. */
    fun alerts(now: Long): List<MonitoringAlert> = listOf(
        MonitoringAlert(
            id = "test-alert-1", source = AlertSource.GRAFANA, severity = AlertSeverity.CRITICAL,
            title = "Disk almost full", summary = "Root volume is at 94 percent",
            targetHostName = "core", targetHostId = 1, instance = "192.0.2.10",
            triggeredAtEpochMs = now - ALERT_AGE_MS,
        ),
        MonitoringAlert(
            id = "test-alert-2", source = AlertSource.UPTIME_KUMA, severity = AlertSeverity.CRITICAL,
            title = "Grafana is down", summary = "https://grafana.example.com",
            targetHostName = "core", targetHostId = 1, state = "down",
        ),
        MonitoringAlert(
            id = "test-alert-3", source = AlertSource.PROMETHEUS, severity = AlertSeverity.WARNING,
            title = "BackupTooOld", summary = "The last backup is 3 days old",
            triggeredAtEpochMs = now - 2 * ALERT_AGE_MS,
        ),
        imageUpdate("docker.io/example/plex:1.41", now - ALERT_AGE_MS),
        imageUpdate("ghcr.io/example/loki:3.2", now - 2 * ALERT_AGE_MS),
    )

    private const val ALERT_AGE_MS = 12 * 60_000L

    private fun imageUpdate(image: String, foundAt: Long) = MonitoringAlert(
        id = "diun:$image", source = AlertSource.DIUN, severity = AlertSeverity.INFO,
        title = "Update: " + image.substringAfterLast('/'), summary = image,
        targetHostName = HostKeyMatcher.UNATTRIBUTED_HOST, triggeredAtEpochMs = foundAt, state = "available",
    )
}
