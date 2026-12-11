package com.onyxlens.helix.testmode

import com.onyxlens.helix.core.api.DockerApi
import com.onyxlens.helix.core.api.SftpApi
import com.onyxlens.helix.core.api.TermixApi
import com.onyxlens.helix.core.api.WsTicket
import com.onyxlens.helix.core.model.DataStatus
import com.onyxlens.helix.core.model.DockerActionResult
import com.onyxlens.helix.core.model.DockerComposeFile
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerLogsResult
import com.onyxlens.helix.core.model.DockerSshSession
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.HealthSummary
import com.onyxlens.helix.core.model.HostHealthItem
import com.onyxlens.helix.core.model.HostMetricsOverview
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.MetricsCollectionStatus
import com.onyxlens.helix.core.model.MetricsSummary
import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.SftpFileContent
import com.onyxlens.helix.core.model.SftpSession
import com.onyxlens.helix.core.model.SftpTransferResult
import com.onyxlens.helix.core.model.SnippetExecutionRequest
import com.onyxlens.helix.core.model.SnippetExecutionResult
import com.onyxlens.helix.core.model.SnippetSecretResolveRequest
import com.onyxlens.helix.core.model.SnippetSecretResolveResult
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.model.WolWakeResult

/** Termix REST gateway that answers from [TestFixtures]. Makes no network call. */
class FakeTermixApi : TermixApi {
    override suspend fun getHosts(): List<TermixHost> = TestFixtures.hosts

    override suspend fun getHost(hostId: Long): TermixHost =
        TestFixtures.hosts.firstOrNull { it.id == hostId }
            ?: throw TermixApiException.HttpError(httpStatus = 404, errorCode = "NOT_FOUND")

    override suspend fun getDataStatus(): DataStatus = DataStatus(unlocked = true)

    override suspend fun createWsTicket(): WsTicket = WsTicket(ticket = "test-mode-ticket")

    override suspend fun getMetricsSummary(): MetricsSummary = MetricsSummary(
        hosts = TestFixtures.hosts.filter { it.status == HostStatus.ONLINE }.map {
            val live = TestFixtures.liveMetrics(it.id)
            HostMetricsOverview(
                hostId = it.id, hostName = it.name, cpuPercent = live.cpuPercent,
                memoryPercent = live.memoryPercent, diskPercent = live.diskPercent,
                uptimeSeconds = live.uptimeSeconds,
            )
        },
        totalHosts = TestFixtures.hosts.size,
        onlineHosts = TestFixtures.hosts.count { it.status == HostStatus.ONLINE },
        timestampEpochMs = TestFixtures.NOW,
    )

    override suspend fun getHealthSummary(): HealthSummary = HealthSummary(
        hosts = TestFixtures.hosts.map {
            HostHealthItem(
                hostId = it.id, hostName = it.name, healthy = it.status == HostStatus.ONLINE,
                status = it.status.name.lowercase(), lastCheckedEpochMs = TestFixtures.NOW,
            )
        },
        healthyCount = TestFixtures.hosts.count { it.status == HostStatus.ONLINE },
        unhealthyCount = TestFixtures.hosts.count { it.status != HostStatus.ONLINE },
        timestampEpochMs = TestFixtures.NOW,
    )

    override suspend fun getLiveHostMetrics(hostId: Long): LiveHostMetrics = TestFixtures.liveMetrics(hostId)

    override suspend fun startHostMetrics(hostId: Long): MetricsCollectionStatus =
        MetricsCollectionStatus(hostId = hostId, started = true, active = true)

    override suspend fun heartbeatHostMetrics(hostId: Long): MetricsCollectionStatus =
        MetricsCollectionStatus(hostId = hostId, started = true, active = true)

    override suspend fun getWolDevices(): List<WolDevice> = TestFixtures.wolDevices

    override suspend fun wakeWolDevice(hostId: Long): WolWakeResult = WolWakeResult(success = true, hostId = hostId)

    override suspend fun wakeHost(hostId: Long): WolWakeResult = WolWakeResult(success = true, hostId = hostId)

    override suspend fun getSnippets(): List<TermixSnippet> = TestFixtures.snippets

    override suspend fun resolveSnippetSecrets(request: SnippetSecretResolveRequest): SnippetSecretResolveResult =
        SnippetSecretResolveResult()

    override suspend fun executeSnippet(request: SnippetExecutionRequest): SnippetExecutionResult {
        val snippet = TestFixtures.snippets.firstOrNull { it.id == request.snippetId }
        return SnippetExecutionResult(
            snippetId = request.snippetId, hostId = request.hostId, success = true, exitCode = 0,
            stdout = "fake output of: ${snippet?.command.orEmpty()}\n",
        )
    }
}

/** Docker Manager gateway over [TestFixtures]. Actions report success and change nothing. */
class FakeDockerApi : DockerApi {
    private fun hostOf(sessionId: String): Long = sessionId.removePrefix(DOCKER_SESSION_PREFIX).toLongOrNull() ?: 0L

    override suspend fun connectSsh(hostId: Long): DockerSshSession =
        DockerSshSession(sessionId = "$DOCKER_SESSION_PREFIX$hostId", hostId = hostId, createdAtEpochMs = TestFixtures.NOW)

    override suspend fun keepaliveSsh(sessionId: String): Boolean = true

    override suspend fun listContainers(sessionId: String, all: Boolean): List<DockerContainer> =
        TestFixtures.containers(hostOf(sessionId)).filter { all || it.isRunning }

    override suspend fun containerAction(
        sessionId: String,
        containerId: String,
        action: DockerContainerAction,
    ): DockerActionResult = DockerActionResult(action = action.wireName, targetId = containerId)

    override suspend fun getContainerLogs(sessionId: String, containerId: String, tail: Int): DockerLogsResult =
        DockerLogsResult(containerId = containerId, logs = TestFixtures.containerLogs(containerId), tail = tail)

    override suspend fun listStacks(sessionId: String): List<DockerStack> = TestFixtures.stacks(hostOf(sessionId))

    override suspend fun listStackContainerNames(sessionId: String, stackName: String): List<String> =
        TestFixtures.containers(hostOf(sessionId)).filter { it.stackName == stackName }.map { it.name }

    override suspend fun getStackCompose(sessionId: String, stackName: String): DockerComposeFile =
        DockerComposeFile(stackName = stackName, content = TestFixtures.composeYaml(stackName))

    override suspend fun updateStackCompose(sessionId: String, stackName: String, content: String): DockerComposeFile =
        DockerComposeFile(stackName = stackName, content = content)

    override suspend fun stackAction(sessionId: String, stackName: String, action: DockerStackAction): DockerActionResult =
        DockerActionResult(action = action.wireName, targetId = stackName)

    private companion object {
        const val DOCKER_SESSION_PREFIX = "test-docker-"
    }
}

/** SFTP gateway over the fake file system in [TestFixtures]. Writes are accepted and dropped. */
class FakeSftpApi : SftpApi {
    override suspend fun connect(hostId: Long): SftpSession =
        SftpSession(sessionId = "test-sftp-$hostId", hostId = hostId, homePath = "/home/admin")

    override suspend fun listFiles(sessionId: String, path: String): List<SftpEntry> = TestFixtures.listDirectory(path)

    override suspend fun readFile(sessionId: String, path: String): SftpFileContent {
        val text = TestFixtures.fileText(path)
        return SftpFileContent(path = path, content = text, sizeBytes = text.length.toLong())
    }

    override suspend fun writeFile(sessionId: String, path: String, content: String): SftpTransferResult =
        SftpTransferResult(sourcePath = path, targetPath = path, bytesTransferred = content.length.toLong())

    override suspend fun downloadFile(sessionId: String, path: String): ByteArray =
        TestFixtures.fileText(path).toByteArray()

    override suspend fun uploadFile(sessionId: String, path: String, bytes: ByteArray): SftpTransferResult =
        SftpTransferResult(targetPath = path, bytesTransferred = bytes.size.toLong())

    override suspend fun transferToHost(
        sourceSessionId: String,
        sourcePath: String,
        targetHostId: Long,
        targetPath: String,
    ): SftpTransferResult = SftpTransferResult(
        sourcePath = sourcePath, targetPath = targetPath, targetHostId = targetHostId,
    )
}
