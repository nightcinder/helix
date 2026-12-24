package com.onyxlens.helix.testmode

import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.PrometheusHostMetrics
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolDevice
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.monitoring.MonitoringRepository
import com.onyxlens.helix.monitoring.HostKeyMatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Monitoring that always reports the same alerts and host metrics from [TestFixtures]. */
class FakeMonitoringRepository : MonitoringRepository {
    private val _snapshot = MutableStateFlow(MonitoringSnapshot())
    override val snapshot: StateFlow<MonitoringSnapshot> = _snapshot.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    override val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    override suspend fun refresh(hosts: List<TermixHost>, wolDevices: List<WolDevice>): Result<MonitoringSnapshot> {
        val next = buildSnapshot(hosts)
        _snapshot.value = next
        return Result.success(next)
    }

    override fun clearData() {
        _snapshot.value = MonitoringSnapshot()
    }

    companion object {
        fun buildSnapshot(hosts: List<TermixHost>, now: Long = System.currentTimeMillis()): MonitoringSnapshot {
            val metrics = hosts.filter { it.isUp() && it.id in TestFixtures.hostsWithMetrics }.associate { host ->
                val live = TestFixtures.liveMetrics(host.id)
                val key = HostKeyMatcher.canonicalKeyForHost(host)
                key to PrometheusHostMetrics(
                    hostKey = key,
                    instanceLabel = "${host.ip}:9100",
                    isUp = true,
                    cpuPercent = live.cpuPercent,
                    memoryPercent = live.memoryPercent,
                    memoryUsedBytes = live.memoryUsedBytes,
                    memoryTotalBytes = live.memoryTotalBytes,
                    diskPercent = live.diskPercent,
                    networkRxBytesPerSec = live.networkRxBytesPerSec,
                    networkTxBytesPerSec = live.networkTxBytesPerSec,
                    uptimeSeconds = live.uptimeSeconds,
                    sourceJob = "node",
                )
            }
            return MonitoringSnapshot(
                alerts = TestFixtures.alerts(now),
                hostMetricsByKey = metrics,
                hostUpByKey = hosts.associate { HostKeyMatcher.canonicalKeyForHost(it) to (it.status == HostStatus.ONLINE) },
                lastUpdatedEpochMs = now,
            )
        }
    }
}
