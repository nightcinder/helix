package com.onyxlens.helix.testmode

import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.core.model.WolDevice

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
    )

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

    /** Compose stacks and containers per host id. Only the hosts with Docker have any. */
    private val stacksByHost: Map<Long, List<DockerStack>> = mapOf(
        1L to listOf(
            DockerStack(name = "media", status = "running", serviceCount = 2, runningCount = 2, hostId = 1),
            DockerStack(name = "monitoring", status = "running", serviceCount = 2, runningCount = 1, hostId = 1),
        ),
        2L to listOf(
            DockerStack(name = "storage", status = "running", serviceCount = 1, runningCount = 1, hostId = 2),
        ),
    )

    private val containersByHost: Map<Long, List<DockerContainer>> = mapOf(
        1L to listOf(
            container("c1media01", "plex", "media", running = true, hostId = 1),
            container("c1media02", "sonarr", "media", running = true, hostId = 1),
            container("c1mon0001", "prometheus", "monitoring", running = true, hostId = 1),
            container("c1mon0002", "grafana", "monitoring", running = false, hostId = 1),
        ),
        2L to listOf(container("c2stor001", "samba", "storage", running = true, hostId = 2)),
    )

    fun stacks(hostId: Long): List<DockerStack> = stacksByHost[hostId].orEmpty()

    fun containers(hostId: Long): List<DockerContainer> = containersByHost[hostId].orEmpty()

    fun containerLogs(containerId: String): String =
        "2023-11-14T22:13:20Z ${containersByHost.values.flatten().firstOrNull { it.id == containerId }?.name ?: containerId} started\n" +
            "2023-11-14T22:13:21Z listening on :8080\n"

    fun composeYaml(stack: String): String =
        "services:\n  $stack:\n    image: example/$stack:latest\n    restart: unless-stopped\n"

    /** A tiny fake file system, keyed by directory path. */
    private val files: Map<String, List<SftpEntry>> = mapOf(
        "/" to listOf(dir("/etc"), dir("/home"), dir("/srv")),
        "/etc" to listOf(file("/etc/hostname", 5), file("/etc/motd", 42)),
        "/home" to listOf(dir("/home/admin")),
        "/home/admin" to listOf(file("/home/admin/notes.txt", 64)),
        "/srv" to emptyList(),
    )

    fun listDirectory(path: String): List<SftpEntry> = files[path.trimEnd('/').ifEmpty { "/" }].orEmpty()

    fun fileText(path: String): String = "Fake contents of $path\n"

    val alerts: List<MonitoringAlert> = listOf(
        MonitoringAlert(
            id = "test-alert-1", source = AlertSource.GRAFANA, severity = AlertSeverity.CRITICAL,
            title = "Disk almost full", summary = "core root volume is at 94 percent",
            targetHostName = "core", targetHostId = 1, instance = "192.0.2.10", triggeredAtEpochMs = NOW,
        ),
        MonitoringAlert(
            id = "test-alert-2", source = AlertSource.UPTIME_KUMA, severity = AlertSeverity.WARNING,
            title = "Grafana is down", summary = "HTTP check failed",
            targetHostName = "core", targetHostId = 1, triggeredAtEpochMs = NOW,
        ),
        MonitoringAlert(
            id = "test-alert-3", source = AlertSource.DIUN, severity = AlertSeverity.INFO,
            title = "New image available", summary = "example/plex has a new tag",
            targetHostName = "core", targetHostId = 1, triggeredAtEpochMs = NOW,
        ),
    )

    private fun container(id: String, name: String, stack: String, running: Boolean, hostId: Long) = DockerContainer(
        id = id, name = name, image = "example/$name:latest",
        state = if (running) "running" else "exited",
        status = if (running) "Up 3 days" else "Exited (0) 2 hours ago",
        stackName = stack, hostId = hostId,
    )

    private fun dir(path: String) =
        SftpEntry(name = path.substringAfterLast('/'), path = path, isDirectory = true, modifiedEpochMs = NOW)

    private fun file(path: String, size: Long) =
        SftpEntry(name = path.substringAfterLast('/'), path = path, sizeBytes = size, modifiedEpochMs = NOW)
}
