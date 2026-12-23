package com.onyxlens.helix.testmode

import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

private const val KB = 1024

/** `GET /host-metrics/managers/live/{id}` of Plugin-Host-Metrics. It has no disk figure: that is in the summary. */
internal object TermixMetricsReplies {
    fun live(hostId: Long?): Reply {
        val host = TestFixtures.hosts.firstOrNull { it.id == hostId } ?: return notFound()
        if (host.id !in TestFixtures.hostsWithMetrics) {
            return failed(FORBIDDEN, "Live updates are disabled", code = "LIVE_DISABLED")
        }
        if (!host.isUp()) return failed(SERVER_ERROR, "Timed out while waiting for handshake")
        val now = TestFixtures.liveMetrics(host.id)
        return Reply(
            OK,
            buildJsonObject {
                put("cpu", now.cpuPercent)
                putJsonArray("cores") { repeat(now.cpuCores ?: 0) { add(now.cpuPercent) } }
                put("memTotalKb", now.memoryTotalBytes?.div(KB))
                put("memUsedKb", now.memoryUsedBytes?.div(KB))
                put("swapTotalKb", 0)
                put("swapUsedKb", 0)
                putJsonArray("load") { now.loadAverage.forEach { add(it) } }
                putJsonArray("net") {
                    addJsonObject {
                        put("name", "eth0")
                        put("rxBps", now.networkRxBytesPerSec)
                        put("txBps", now.networkTxBytesPerSec)
                    }
                }
                putJsonArray("procs") {
                    addJsonObject {
                        put("pid", 1)
                        put("name", "systemd")
                        put("cpu", now.cpuPercent)
                        put("memKb", KB)
                        put("state", "S")
                    }
                }
                put("uptime", now.uptimeSeconds)
                putJsonObject("netTotals") {
                    put("rx", 1_000_000)
                    put("tx", 500_000)
                }
                put("minIntervalS", 2)
            },
        )
    }
}
