package com.onyxlens.helix.ui.panels

import com.onyxlens.helix.core.model.SiteConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.util.Locale

/** Where the phone/headset currently sits relative to the homelab. */
enum class NetworkLocation(val label: String) {
    /** Resolve not finished yet. */
    CHECKING("..."),
    LAN("LAN"),
    WAN("WAN"),
}

/**
 * Decides LAN vs WAN by resolving the configured homelab hostnames through system/active-network DNS:
 * inside the house (or over a home VPN that pushes split-horizon DNS) at least one home host resolves to
 * a private RFC 1918 address; off-LAN every candidate resolves either to a public IP or NXDOMAIN.
 *
 * Checking all configured home hosts (Termix, Prometheus, Grafana, Authentik) means:
 * - Removing the public Termix DNS record works cleanly: NXDOMAIN off-LAN counts as WAN (not an error),
 *   and on-LAN split-horizon DNS still returns an RFC 1918 address.
 * - LAN detection does not depend solely on a public DNS record.
 *
 * The resolver is injectable so the decision logic is unit-testable without a network.
 */
class NetworkLocationClassifier(
    private val hosts: List<String>,
    private val resolver: (String) -> List<String> = DEFAULT_RESOLVER,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(
        host: String = DEFAULT_HOST,
        resolver: (String) -> List<String> = DEFAULT_RESOLVER,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(
        hosts = listOf(host),
        resolver = resolver,
        dispatcher = dispatcher,
    )

    /** LAN when any resolved address is a homelab LAN address, otherwise WAN. */
    fun classify(addresses: List<String>): NetworkLocation =
        if (addresses.any { isLanAddress(it) }) NetworkLocation.LAN else NetworkLocation.WAN

    /**
     * Resolves each configured home host in order. Returns [NetworkLocation.LAN] as soon as any host
     * answers with an RFC 1918 private address; NXDOMAIN, resolver failures, public IPs, or no configured
     * hosts count as [NetworkLocation.WAN] (off-LAN).
     */
    suspend fun check(): NetworkLocation = withContext(dispatcher) {
        val candidates = hosts
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (candidates.isEmpty()) return@withContext NetworkLocation.WAN
        for (candidate in candidates) {
            val addresses = runCatching { resolver(candidate) }.getOrNull().orEmpty()
            if (addresses.any { isLanAddress(it) }) {
                return@withContext NetworkLocation.LAN
            }
        }
        NetworkLocation.WAN
    }

    companion object {
        private const val IPV4_OCTET_COUNT = 4
        private const val MAX_OCTET = 255
        private const val PRIVATE_10_PREFIX = 10
        private const val PRIVATE_172_PREFIX = 172
        private const val PRIVATE_172_MIN = 16
        private const val PRIVATE_172_MAX = 31
        private const val PRIVATE_192_PREFIX = 192
        private const val PRIVATE_192_SECOND = 168

        private val DEFAULT_RESOLVER: (String) -> List<String> = { name ->
            InetAddress.getAllByName(name).mapNotNull { it.hostAddress }
        }

        /** Host part of the build-time Termix URL (HELIX_TERMIX_URL); blank when not configured. */
        val DEFAULT_HOST: String = hostOf(SiteConfig.TERMIX_URL)

        /** Distinct host parts of all build-time home URLs (Termix, Prometheus, Grafana, Authentik). */
        val DEFAULT_HOSTS: List<String> = hostsFromUrls(
            SiteConfig.TERMIX_URL,
            SiteConfig.PROMETHEUS_URL,
            SiteConfig.GRAFANA_URL,
            SiteConfig.AUTHENTIK_URL,
        )

        /** Host part of a base URL (`https://termix.example.com:8443/x` -> `termix.example.com`); blank in, blank out. */
        fun hostOf(baseUrl: String): String =
            baseUrl.trim().substringAfter("://").substringBefore('/').substringBefore(':')

        /** Extracts distinct non-blank hostnames from one or more base URLs, preserving order. */
        fun hostsFromUrls(vararg baseUrls: String): List<String> =
            baseUrls.map(::hostOf)
                .map { it.trim().lowercase(Locale.US) }
                .filter { it.isNotEmpty() }
                .distinct()

        /** True for a dotted-quad private address: 10.0.0.0/8, 172.16.0.0/12 or 192.168.0.0/16. */
        fun isLanAddress(address: String): Boolean {
            val parts = address.trim().split('.')
            if (parts.size != IPV4_OCTET_COUNT) return false
            val octets = parts.map { it.toIntOrNull() ?: return false }
            if (octets.any { it !in 0..MAX_OCTET }) return false
            return when {
                octets[0] == PRIVATE_10_PREFIX -> true
                octets[0] == PRIVATE_172_PREFIX && octets[1] in PRIVATE_172_MIN..PRIVATE_172_MAX -> true
                octets[0] == PRIVATE_192_PREFIX && octets[1] == PRIVATE_192_SECOND -> true
                else -> false
            }
        }
    }
}
