package com.onyxlens.helix.testmode

import com.onyxlens.helix.core.api.TermixApi
import com.onyxlens.helix.core.api.WsTicket
import com.onyxlens.helix.core.model.DataStatus
import com.onyxlens.helix.core.model.HealthSummary
import com.onyxlens.helix.core.model.HostHealthItem
import com.onyxlens.helix.core.model.HostMetricsOverview
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.core.model.MetricsCollectionStatus
import com.onyxlens.helix.core.model.MetricsSummary
import com.onyxlens.helix.core.model.SnippetExecutionRequest
import com.onyxlens.helix.core.model.SnippetExecutionResult
import com.onyxlens.helix.core.model.SnippetSecretResolveRequest
import com.onyxlens.helix.core.model.SnippetSecretResolveResult
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.model.WolWakeResult

/**
 * Termix REST gateway that answers from [TestFixtures]. Makes no network call. Live metrics come through [client], the
 * real API client on top of [FakeTermixServer].
 */
class FakeTermixApi(private val client: TermixApi) : TermixApi {
    override suspend fun getHosts(): List<TermixHost> = TestFixtures.hosts

    override suspend fun getHost(hostId: Long): TermixHost =
        TestFixtures.hosts.firstOrNull { it.id == hostId }
            ?: throw TermixApiException.HttpError(httpStatus = 404, errorCode = "NOT_FOUND")

    override suspend fun getDataStatus(): DataStatus = DataStatus(unlocked = true)

    override suspend fun createWsTicket(): WsTicket = WsTicket(ticket = "test-mode-ticket")

    override suspend fun getMetricsSummary(): MetricsSummary = MetricsSummary(
        hosts = TestFixtures.hosts.filter { it.isUp() && it.id in TestFixtures.hostsWithMetrics }.map {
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

    override suspend fun getLiveHostMetrics(hostId: Long): LiveHostMetrics = client.getLiveHostMetrics(hostId)

    override suspend fun startHostMetrics(hostId: Long): MetricsCollectionStatus =
        MetricsCollectionStatus(hostId = hostId, started = true, active = true)

    override suspend fun heartbeatHostMetrics(hostId: Long): MetricsCollectionStatus =
        MetricsCollectionStatus(hostId = hostId, started = true, active = true)

    override suspend fun getWolDevices(): List<WolDevice> = TestFixtures.wolDevices

    override suspend fun wakeWolDevice(hostId: Long): WolWakeResult = wakeHost(hostId)

    /** As the real plugin does: it says 404 for a host without a Wake-on-LAN device. */
    override suspend fun wakeHost(hostId: Long): WolWakeResult {
        if (TestFixtures.wolDevices.none { it.hostId == hostId }) {
            throw TermixApiException.HttpError(
                httpStatus = 404,
                errorCode = "WOL_DEVICE_NOT_FOUND",
                message = "No Wake-on-LAN device for this host",
            )
        }
        return WolWakeResult(success = true, hostId = hostId)
    }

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
