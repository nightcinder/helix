package com.onyxlens.helix.tailnet

import com.onyxlens.helix.ui.panels.NetworkLocation
import com.onyxlens.helix.ui.panels.NetworkLocationClassifier
import java.util.Locale

/** Logical traffic family for HTTP/WSS requests made by Helix. */
internal enum class HomeServiceFamily {
    TERMIX,
    AUTHENTIK,
    PROMETHEUS,
    GRAFANA,
    HOUSE,
    OTHER,
}

/** Configured home service hostnames used to classify outgoing HTTP/WSS requests and probe LAN DNS. */
internal data class HomeServiceHosts(
    val termixHost: String = "",
    val authentikHost: String = "",
    val prometheusHost: String = "",
    val grafanaHost: String = "",
    val houseHost: String = "",
) {
    private val normTermix = termixHost.normalizeHost()
    private val normAuthentik = authentikHost.normalizeHost()
    private val normPrometheus = prometheusHost.normalizeHost()
    private val normGrafana = grafanaHost.normalizeHost()
    private val normHouse = houseHost.normalizeHost()

    /**
     * Classifies [hostname] into a home service family or [HomeServiceFamily.OTHER].
     * Media hosts (Jellyfin, YouTube, Spotify, SponsorBlock) and unknown hosts always return [HomeServiceFamily.OTHER].
     */
    fun classify(hostname: String): HomeServiceFamily {
        val candidate = hostname.normalizeHost()
        if (candidate.isEmpty()) return HomeServiceFamily.OTHER
        return when (candidate) {
            normTermix -> HomeServiceFamily.TERMIX
            normAuthentik -> HomeServiceFamily.AUTHENTIK
            normPrometheus -> HomeServiceFamily.PROMETHEUS
            normGrafana -> HomeServiceFamily.GRAFANA
            normHouse -> HomeServiceFamily.HOUSE
            else -> HomeServiceFamily.OTHER
        }
    }

    /** Distinct non-blank hostnames checked by LAN detection, in priority order. */
    fun candidateLanHosts(): List<String> =
        listOf(normTermix, normPrometheus, normGrafana, normHouse, normAuthentik)
            .filter { it.isNotEmpty() }
            .distinct()

    companion object {
        fun fromUrls(
            termixUrl: String,
            authentikUrl: String,
            prometheusUrl: String,
            grafanaUrl: String,
            houseUrl: String = "",
        ): HomeServiceHosts = HomeServiceHosts(
            termixHost = NetworkLocationClassifier.hostOf(termixUrl),
            authentikHost = NetworkLocationClassifier.hostOf(authentikUrl),
            prometheusHost = NetworkLocationClassifier.hostOf(prometheusUrl),
            grafanaHost = NetworkLocationClassifier.hostOf(grafanaUrl),
            houseHost = NetworkLocationClassifier.hostOf(houseUrl),
        )

        private fun String.normalizeHost(): String = trim().trimEnd('.').lowercase(Locale.US)
    }
}

/** Routing outcome for a single home or non-home host lookup. */
internal sealed class HomeRouteDecision {
    /** Direct DNS + TCP (LAN, media/non-home hosts, or blank HELIX_TAILNET_HOME_HOST). */
    data object Direct : HomeRouteDecision()

    /** Dial Traefik :443 over the embedded tsnet node, keeping the real URL, Host header, SNI and TLS verification. */
    data object Tsnet : HomeRouteDecision()

    /** Off-LAN public HTTPS fallback when tsnet is unavailable (Termix and Authentik for now). */
    data object PublicFallback : HomeRouteDecision()

    /** Service has no public route and tsnet is unavailable (Prometheus and Grafana). */
    data class Unavailable(val reason: String) : HomeRouteDecision()
}

/**
 * Single decision table for off-LAN home traffic and public HTTPS fallback.
 *
 * Removing public Termix access later is a one-line change here: remove [HomeServiceFamily.TERMIX] from
 * [PUBLIC_FALLBACK_FAMILIES].
 */
internal class HomeRoutePolicy(
    private val publicFallbackFamilies: Set<HomeServiceFamily> = PUBLIC_FALLBACK_FAMILIES,
) {
    fun decide(
        family: HomeServiceFamily,
        location: NetworkLocation,
        homeHostConfigured: Boolean,
        tailnetAvailable: Boolean,
        unavailableReason: String = DEFAULT_UNAVAILABLE_REASON,
    ): HomeRouteDecision = when {
        family == HomeServiceFamily.OTHER -> HomeRouteDecision.Direct
        !homeHostConfigured -> HomeRouteDecision.Direct
        location == NetworkLocation.LAN -> HomeRouteDecision.Direct
        tailnetAvailable -> HomeRouteDecision.Tsnet
        family in publicFallbackFamilies -> HomeRouteDecision.PublicFallback
        else -> HomeRouteDecision.Unavailable(unavailableReason.ifBlank { DEFAULT_UNAVAILABLE_REASON })
    }

    companion object {
        /**
         * Services that keep a public HTTPS fallback off-LAN while tsnet is unavailable.
         * Authentik stays public (Passkey Digital Asset Links and browser flows need it); Termix fallback
         * stays here until public Termix access is retired.
         */
        val PUBLIC_FALLBACK_FAMILIES: Set<HomeServiceFamily> = setOf(
            HomeServiceFamily.TERMIX,
            HomeServiceFamily.AUTHENTIK,
        )

        const val DEFAULT_UNAVAILABLE_REASON =
            "Off-LAN access requires Tailscale. Sign in to Tailscale or reconnect to the home LAN."
    }
}
