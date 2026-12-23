package com.onyxlens.helix.ui

import com.onyxlens.helix.core.model.HealthSummary
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.monitoring.HostKeyMatcher
import com.onyxlens.helix.ui.theme.HelixStatus

/**
 * Resolves a host's effective status across Termix health checks, merged host status, and Prometheus/TCP
 * reachability (`hostUpByKey`), ensuring `HostHealthItem` entries with `UNKNOWN` status never mask
 * live Prometheus / WOL / TCP reachability results. Shared by the Panels and Tree cockpits so both show
 * the same status.
 */
fun resolveHostStatus(
    host: TermixHost,
    health: HealthSummary?,
    hostUpByKey: Map<String, Boolean> = emptyMap(),
): HostStatus {
    health?.hosts
        ?.firstOrNull { it.hostId == host.id }
        ?.resolvedStatus
        ?.takeIf { it != HostStatus.UNKNOWN }
        ?.let { return it }

    val isUp = hostUpByKey[HostKeyMatcher.canonicalKeyForHost(host)]
    if (isUp != null) {
        if (host.status == HostStatus.UNKNOWN) {
            return if (isUp) HostStatus.ONLINE else HostStatus.OFFLINE
        }
        if (host.status == HostStatus.OFFLINE && isUp) {
            return HostStatus.ONLINE
        }
    }
    return host.status
}

/** How a host status looks. Every layout uses this one, so a host never looks up in one and unknown in another. */
fun HostStatus.toHelixStatus(): HelixStatus = when (this) {
    HostStatus.ONLINE -> HelixStatus.Healthy
    HostStatus.DEGRADED, HostStatus.SLEEPING -> HelixStatus.Warning
    HostStatus.OFFLINE -> HelixStatus.Error
    HostStatus.UNKNOWN -> HelixStatus.Unknown
}
