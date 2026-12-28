package com.onyxlens.helix.tailnet

import com.onyxlens.helix.ui.panels.NetworkLocation
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/** Helix refuses, or cannot make, a connection to a home service. The user reads the message: no address in it. */
internal class HomeRouteUnavailableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * In-process loopback sentinel handed from [HomeRoutingDns] to [HomeRoutingSocketFactory].
 *
 * Keeping the real HTTPS/WSS URL on OkHttp means OkHttp preserves the real Host header, TLS SNI,
 * TrustManager chain verification, HostnameVerifier check, and cookie-jar domain matching; only the
 * underlying TCP `connect()` is redirected to the embedded tsnet loopback relay (`127.0.0.1:<port>`).
 */
internal object TsnetSentinel {
    // 127.0.0.254 inside loopback; HomeRoutingSocketFactory rewrites it before connect.
    private const val LOOPBACK_FIRST = 127
    private const val SENTINEL_LAST = 254
    private val BYTES = byteArrayOf(LOOPBACK_FIRST.toByte(), 0, 0, SENTINEL_LAST.toByte())

    fun addressFor(hostname: String): InetAddress = InetAddress.getByAddress(hostname, BYTES)

    fun isSentinel(address: InetAddress?): Boolean =
        address != null && address.address.contentEquals(BYTES)
}

/** Concrete resolution returned by [HomeRouteRouter] for one OkHttp lookup. */
internal sealed class ResolvedHomeRoute {
    data object Direct : ResolvedHomeRoute()
    data object PublicFallback : ResolvedHomeRoute()
    data class Tsnet(val localPort: Int) : ResolvedHomeRoute()
    data class Unavailable(val reason: String) : ResolvedHomeRoute()
}

/** Coordinates host classification, LAN status, [HomeTailnetAccess], and [HomeRoutePolicy]. */
internal class HomeRouteRouter(
    private val hostsProvider: () -> HomeServiceHosts,
    private val locationProvider: () -> NetworkLocation,
    private val ensureLocationChecked: () -> NetworkLocation,
    private val tailnet: HomeTailnetAccess,
    private val policy: HomeRoutePolicy = HomeRoutePolicy(),
) {
    fun resolveForHost(hostname: String): ResolvedHomeRoute {
        val family = hostsProvider().classify(hostname)
        val location = if (family == HomeServiceFamily.OTHER || !tailnet.hasHomeHost) {
            NetworkLocation.LAN
        } else {
            resolveCurrentLocation()
        }
        return if (family == HomeServiceFamily.OTHER || !tailnet.hasHomeHost || location == NetworkLocation.LAN) {
            ResolvedHomeRoute.Direct
        } else {
            val forward = tailnet.awaitHomeForwardPort()
            val unavailableReason = (forward as? HomeForwardResolution.Unavailable)?.reason
                ?: HomeRoutePolicy.DEFAULT_UNAVAILABLE_REASON
            when (
                val decision = policy.decide(
                    family = family,
                    location = location,
                    homeHostConfigured = tailnet.hasHomeHost,
                    tailnetAvailable = forward is HomeForwardResolution.Ready,
                    unavailableReason = unavailableReason,
                )
            ) {
                HomeRouteDecision.Direct -> ResolvedHomeRoute.Direct
                HomeRouteDecision.PublicFallback -> ResolvedHomeRoute.PublicFallback
                HomeRouteDecision.Tsnet -> ResolvedHomeRoute.Tsnet((forward as HomeForwardResolution.Ready).localPort)
                is HomeRouteDecision.Unavailable -> ResolvedHomeRoute.Unavailable(decision.reason)
            }
        }
    }

    fun currentTsnetPort(): Int? = tailnet.currentHomeForwardPort

    /** When a home request fails, tells whether a new relay dial failure explains it. */
    fun noteHomeRequestFailure(hostname: String): String? =
        if (hostsProvider().classify(hostname) == HomeServiceFamily.OTHER ||
            !tailnet.hasHomeHost ||
            resolveCurrentLocation() == NetworkLocation.LAN
        ) {
            null
        } else {
            tailnet.noteHomeRelayFailure()
        }

    /** Rejects cleartext (`http://` / `ws://`) for off-LAN home traffic whenever tsnet home routing is configured. */
    fun rejectCleartextIfOffLanHome(url: HttpUrl) {
        val isOffLanHomeCleartext = !url.isHttps &&
            tailnet.hasHomeHost &&
            hostsProvider().classify(url.host) != HomeServiceFamily.OTHER &&
            resolveCurrentLocation() != NetworkLocation.LAN
        if (isOffLanHomeCleartext) {
            throw HomeRouteUnavailableException(CLEARTEXT_REJECTED_MESSAGE)
        }
    }

    private fun resolveCurrentLocation(): NetworkLocation {
        val current = locationProvider()
        return if (current == NetworkLocation.CHECKING) ensureLocationChecked() else current
    }

    companion object {
        const val CLEARTEXT_REJECTED_MESSAGE =
            "Cleartext HTTP/WS is not allowed to off-LAN home services; use https:// or wss://."
    }
}

/**
 * Application interceptor guarding the off-LAN home path against cleartext (`http://` / `ws://`).
 * OkHttp translates `wss://` to `https://` before interceptors, so `url.isHttps` is true for both HTTPS and WSS.
 */
internal class HomeRoutingInterceptor(
    private val router: HomeRouteRouter,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        router.rejectCleartextIfOffLanHome(request.url)
        return proceedWithHomeReason(chain, request)
    }

    private fun proceedWithHomeReason(chain: Interceptor.Chain, request: Request): Response {
        val failure = try {
            return chain.proceed(request)
        } catch (e: IOException) {
            e
        }
        val reason = if (failure is HomeRouteUnavailableException) {
            null
        } else {
            router.noteHomeRequestFailure(request.url.host)
        }
        if (reason != null) throw HomeRouteUnavailableException(reason, failure)
        throw failure
    }
}

/**
 * OkHttp [Dns] implementation that returns [TsnetSentinel] for off-LAN home requests routed through tsnet,
 * delegates to [systemDns] for direct LAN, media, or public fallback traffic, and throws
 * [HomeRouteUnavailableException] when a tsnet-only service (Prometheus/Grafana) has no route.
 */
internal class HomeRoutingDns(
    private val router: HomeRouteRouter,
    private val systemDns: Dns = Dns.SYSTEM,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        when (val resolved = router.resolveForHost(hostname)) {
            ResolvedHomeRoute.Direct,
            ResolvedHomeRoute.PublicFallback,
            -> systemDns.lookup(hostname)
            is ResolvedHomeRoute.Tsnet -> listOf(TsnetSentinel.addressFor(hostname))
            is ResolvedHomeRoute.Unavailable -> throw HomeRouteUnavailableException(resolved.reason)
        }
}

/**
 * OkHttp [SocketFactory] that creates real platform [Socket] instances (preserving the OS file descriptor
 * expected by Conscrypt TLS on Android) and rewrites only [TsnetSentinel] connects to `127.0.0.1:<tsnetPort>`.
 */
internal class HomeRoutingSocketFactory(
    private val tsnetPortProvider: () -> Int?,
) : SocketFactory() {

    override fun createSocket(): Socket = RedirectingSocket(tsnetPortProvider)

    override fun createSocket(host: String, port: Int): Socket =
        createSocket().apply { connect(InetSocketAddress(host, port)) }

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        createSocket().apply {
            bind(InetSocketAddress(localHost, localPort))
            connect(InetSocketAddress(host, port))
        }

    override fun createSocket(host: InetAddress, port: Int): Socket =
        createSocket().apply { connect(InetSocketAddress(host, port)) }

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        createSocket().apply {
            bind(InetSocketAddress(localAddress, localPort))
            connect(InetSocketAddress(address, port))
        }

    private class RedirectingSocket(
        private val tsnetPortProvider: () -> Int?,
    ) : Socket() {
        override fun connect(endpoint: SocketAddress?) {
            connect(endpoint, 0)
        }

        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            val inet = endpoint as? InetSocketAddress
            if (inet != null && TsnetSentinel.isSentinel(inet.address)) {
                // Read the live relay at connect time: a relay cleared by a network change fails here
                // with Helix's own words, and the next try resolves a fresh route.
                val port = tsnetPortProvider()
                    ?: throw HomeRouteUnavailableException(RELAY_UNAVAILABLE_MESSAGE)
                try {
                    // The Go listener is tcp4 on 127.0.0.1; use IPv4 loopback explicitly on every platform.
                    super.connect(InetSocketAddress(IPV4_LOOPBACK, port), timeout)
                } catch (e: IOException) {
                    throw HomeRouteUnavailableException(RELAY_UNAVAILABLE_MESSAGE, e)
                }
            } else {
                super.connect(endpoint, timeout)
            }
        }
    }

    companion object {
        private const val RELAY_UNAVAILABLE_MESSAGE = "Embedded Tailscale home relay is unavailable."
        private val IPV4_LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    }
}
