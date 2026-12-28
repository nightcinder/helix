package com.onyxlens.helix.tailnet

import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.monitoring.DiunLogAlertSource
import com.onyxlens.helix.monitoring.GrafanaAlertsClient
import com.onyxlens.helix.monitoring.MonitoringRepositoryImpl
import com.onyxlens.helix.monitoring.PrometheusApiClient
import com.onyxlens.helix.ui.panels.NetworkLocation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.ExtendedSSLSession
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class HomeRoutingPolicyAndNetworkTest {

    private val homeHosts = HomeServiceHosts.fromUrls(
        termixUrl = "https://termix.example.com",
        authentikUrl = "https://auth.example.com",
        prometheusUrl = "https://prometheus.example.com",
        grafanaUrl = "https://grafana.example.com",
        houseUrl = "https://house.example.com",
    )

    @Test
    fun lanRoutesAllFamiliesDirectly_andMediaAlwaysDirect() {
        val tailnet = FakeHomeTailnet(hasHomeHost = true, resolution = HomeForwardResolution.Ready(41234))
        val router = HomeRouteRouter(
            hostsProvider = { homeHosts },
            locationProvider = { NetworkLocation.LAN },
            ensureLocationChecked = { NetworkLocation.LAN },
            tailnet = tailnet,
        )

        val allHosts = listOf(
            "termix.example.com",
            "auth.example.com",
            "prometheus.example.com",
            "grafana.example.com",
            "house.example.com",
            "jellyfin.example.com",
            "www.youtube.com",
            "api.spotify.com",
            "sponsor.ajay.app",
        )
        for (host in allHosts) {
            assertEquals("LAN $host should be Direct", ResolvedHomeRoute.Direct, router.resolveForHost(host))
        }
    }

    @Test
    fun offLanWithTsnetUp_routesHomeFamiliesViaTsnet_andMediaStaysDirect() {
        val tailnet = FakeHomeTailnet(hasHomeHost = true, resolution = HomeForwardResolution.Ready(44321))
        val router = HomeRouteRouter(
            hostsProvider = { homeHosts },
            locationProvider = { NetworkLocation.WAN },
            ensureLocationChecked = { NetworkLocation.WAN },
            tailnet = tailnet,
        )

        val homeList = listOf(
            "termix.example.com",
            "auth.example.com",
            "prometheus.example.com",
            "grafana.example.com",
            "house.example.com",
        )
        for (host in homeList) {
            assertEquals(
                "Off-LAN $host should route through tsnet",
                ResolvedHomeRoute.Tsnet(44321),
                router.resolveForHost(host),
            )
        }

        val mediaList = listOf(
            "jellyfin.example.com",
            "www.youtube.com",
            "api.spotify.com",
            "accounts.spotify.com",
            "sponsor.ajay.app",
        )
        for (host in mediaList) {
            assertEquals(
                "Media host $host must stay Direct off-LAN",
                ResolvedHomeRoute.Direct,
                router.resolveForHost(host),
            )
        }
    }

    @Test
    fun offLanWithTsnetUnavailable_fallsBackForTermixAndAuthentik_andBlocksMonitoring() {
        val cases = listOf(
            TailnetNode.NEEDS_LOGIN_MESSAGE,
            "Could not start the embedded Tailscale node.",
            TailnetNode.STARTING_TIMEOUT_MESSAGE,
        )
        for (reason in cases) {
            val tailnet = FakeHomeTailnet(
                hasHomeHost = true,
                resolution = HomeForwardResolution.Unavailable(reason),
            )
            val router = HomeRouteRouter(
                hostsProvider = { homeHosts },
                locationProvider = { NetworkLocation.WAN },
                ensureLocationChecked = { NetworkLocation.WAN },
                tailnet = tailnet,
            )

            assertEquals(ResolvedHomeRoute.PublicFallback, router.resolveForHost("termix.example.com"))
            assertEquals(ResolvedHomeRoute.PublicFallback, router.resolveForHost("auth.example.com"))
            assertEquals(ResolvedHomeRoute.Unavailable(reason), router.resolveForHost("prometheus.example.com"))
            assertEquals(ResolvedHomeRoute.Unavailable(reason), router.resolveForHost("grafana.example.com"))
            assertEquals(ResolvedHomeRoute.Unavailable(reason), router.resolveForHost("house.example.com"))
            assertEquals(ResolvedHomeRoute.Direct, router.resolveForHost("jellyfin.example.com"))
        }
    }

    @Test
    fun removingPublicTermixFallbackIsOneLinePolicyChange() {
        val policy = HomeRoutePolicy(publicFallbackFamilies = setOf(HomeServiceFamily.AUTHENTIK))
        val decision = policy.decide(
            family = HomeServiceFamily.TERMIX,
            location = NetworkLocation.WAN,
            homeHostConfigured = true,
            tailnetAvailable = false,
            unavailableReason = "Sign in to Tailscale",
        )
        assertEquals(HomeRouteDecision.Unavailable("Sign in to Tailscale"), decision)
    }

    @Test
    fun blankHomeHost_keepsTodaysBehaviorForAllFamilies() {
        val tailnet = FakeHomeTailnet(
            hasHomeHost = false,
            resolution = HomeForwardResolution.Unavailable(TAILNET_UNAVAILABLE),
        )
        val router = HomeRouteRouter(
            hostsProvider = { homeHosts },
            locationProvider = { NetworkLocation.WAN },
            ensureLocationChecked = { NetworkLocation.WAN },
            tailnet = tailnet,
        )

        val homeNames = listOf(
            "termix.example.com",
            "auth.example.com",
            "prometheus.example.com",
            "grafana.example.com",
        )
        for (host in homeNames) {
            assertEquals(ResolvedHomeRoute.Direct, router.resolveForHost(host))
        }
        assertEquals(0, tailnet.startedCount)
    }

    @Test
    fun offLanMonitoringUnavailable_surfacesCleanSourceErrorsWithoutCrashing() = runBlocking {
        val reason = TailnetNode.NEEDS_LOGIN_MESSAGE
        val tailnet = FakeHomeTailnet(
            hasHomeHost = true,
            resolution = HomeForwardResolution.Unavailable(reason),
        )
        val router = HomeRouteRouter(
            hostsProvider = { homeHosts },
            locationProvider = { NetworkLocation.WAN },
            ensureLocationChecked = { NetworkLocation.WAN },
            tailnet = tailnet,
        )
        val client = OkHttpClient.Builder()
            .dns(HomeRoutingDns(router))
            .socketFactory(HomeRoutingSocketFactory { router.currentTsnetPort() })
            .addInterceptor(HomeRoutingInterceptor(router))
            .build()

        val prom = PrometheusApiClient(client, baseUrlProvider = { "https://prometheus.example.com" })
        val grafana = GrafanaAlertsClient(client, baseUrlProvider = { "https://grafana.example.com" })
        val diun = DiunLogAlertSource(
            dockerApi = java.lang.reflect.Proxy.newProxyInstance(
                com.onyxlens.helix.core.api.DockerApi::class.java.classLoader,
                arrayOf(com.onyxlens.helix.core.api.DockerApi::class.java),
            ) { _, _, _ -> throw UnsupportedOperationException() } as com.onyxlens.helix.core.api.DockerApi,
            diunHostName = "",
        )
        val repo = MonitoringRepositoryImpl(prom, grafana, diun)

        val result = repo.refresh(hosts = emptyList(), wolDevices = emptyList())
        assertTrue("Monitoring refresh should succeed with sourceErrors, not crash", result.isSuccess)
        val snapshot = result.getOrThrow()
        assertTrue(
            "Prometheus error should explain Tailscale state: ${snapshot.sourceErrors[AlertSource.PROMETHEUS]}",
            snapshot.sourceErrors[AlertSource.PROMETHEUS]?.contains("Tailscale", ignoreCase = true) == true,
        )
        assertTrue(
            "Grafana error should explain Tailscale state: ${snapshot.sourceErrors[AlertSource.GRAFANA]}",
            snapshot.sourceErrors[AlertSource.GRAFANA]?.contains("Tailscale", ignoreCase = true) == true,
        )
    }

    @Test
    fun aRelayThatIsGone_isReportedInHelixOwnWords() {
        val socket = HomeRoutingSocketFactory { null }.createSocket()
        val sentinel = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 254.toByte()))
        assertThrows(HomeRouteUnavailableException::class.java) {
            socket.connect(InetSocketAddress(sentinel, 443))
        }
    }

    @Test
    fun tsnetPathPreservesRealHostnameSniAndHostHeader_forHttpsAndWss() {
        val goodCert = generateSelfSignedCert(
            "termix.example.com",
            "auth.example.com",
            "prometheus.example.com",
            "grafana.example.com",
        )
        val goodBackend = TlsEchoServer(goodCert)
        val tcpRelay = LoopbackTcpRelay(goodBackend.port)
        val directFallback = TlsEchoServer(goodCert)
        try {
            val tailnet = FakeHomeTailnet(hasHomeHost = true, resolution = HomeForwardResolution.Ready(tcpRelay.port))
            val client = routedTlsClient(tailnet, goodCert) { NetworkLocation.WAN }

            val homeNames = listOf(
                "termix.example.com",
                "auth.example.com",
                "prometheus.example.com",
                "grafana.example.com",
            )
            for (host in homeNames) {
                client.newCall(Request.Builder().url("https://$host:${directFallback.port}/check").build())
                    .execute()
                    .use { resp ->
                        assertEquals(200, resp.code)
                        assertEquals("sni=$host host=$host:${directFallback.port}", resp.body.string())
                    }
            }
            assertEquals(4, tcpRelay.acceptedConnections.get())
            assertEquals(0, directFallback.requestsServed.get())

            val wsOpened = CountDownLatch(1)
            val wsClosed = CountDownLatch(1)
            val wsFailure = AtomicReference<Throwable?>(null)
            val wsUrl = "wss://termix.example.com:${directFallback.port}/plugin-ws/ssh-terminal/terminal"
            val ws = client.newWebSocket(
                Request.Builder().url(wsUrl).build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        wsOpened.countDown()
                        webSocket.close(1000, "done")
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        wsClosed.countDown()
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        wsFailure.set(t)
                        wsOpened.countDown()
                        wsClosed.countDown()
                    }
                },
            )
            assertTrue("WSS handshake timed out", wsOpened.await(5, TimeUnit.SECONDS))
            assertTrue("WSS close timed out", wsClosed.await(5, TimeUnit.SECONDS))
            assertEquals("WSS failed: ${wsFailure.get()}", null, wsFailure.get())
            assertEquals("termix.example.com", goodBackend.lastSni.get())
            assertEquals("termix.example.com:${directFallback.port}", goodBackend.lastHost.get())
            assertEquals(5, tcpRelay.acceptedConnections.get())
            ws.cancel()
        } finally {
            tcpRelay.close()
            goodBackend.close()
            directFallback.close()
        }
    }

    @Test
    fun lanDirect_mediaDirect_andOffLanPublicFallback_bypassTsnetRelay() {
        val goodCert = generateSelfSignedCert("termix.example.com", "auth.example.com", "jellyfin.example.com")
        val tsnetBackend = TlsEchoServer(goodCert)
        val tcpRelay = LoopbackTcpRelay(tsnetBackend.port)
        val directServer = TlsEchoServer(goodCert)
        try {
            var location = NetworkLocation.WAN
            val tailnet = FakeHomeTailnet(hasHomeHost = true, resolution = HomeForwardResolution.Ready(tcpRelay.port))
            val client = routedTlsClient(tailnet, goodCert) { location }

            // Media stays direct even off-LAN with tsnet up.
            val mediaReq = Request.Builder()
                .url("https://jellyfin.example.com:${directServer.port}/System/Info")
                .build()
            client.newCall(mediaReq).execute().use { assertEquals(200, it.code) }
            assertEquals(0, tcpRelay.acceptedConnections.get())
            assertEquals(1, directServer.requestsServed.get())

            // LAN stays direct for Termix.
            location = NetworkLocation.LAN
            client.connectionPool.evictAll()
            client.newCall(Request.Builder().url("https://termix.example.com:${directServer.port}/lan").build())
                .execute()
                .use { assertEquals(200, it.code) }
            assertEquals(0, tcpRelay.acceptedConnections.get())
            assertEquals(2, directServer.requestsServed.get())

            // Off-LAN with tsnet unavailable falls back to public HTTPS for Termix & Authentik.
            location = NetworkLocation.WAN
            tailnet.resolution = HomeForwardResolution.Unavailable(TailnetNode.NEEDS_LOGIN_MESSAGE)
            client.connectionPool.evictAll()
            client.newCall(Request.Builder().url("https://termix.example.com:${directServer.port}/fallback").build())
                .execute()
                .use { assertEquals(200, it.code) }
            client.newCall(Request.Builder().url("https://auth.example.com:${directServer.port}/api/v3/").build())
                .execute()
                .use { assertEquals(200, it.code) }
            assertEquals(0, tcpRelay.acceptedConnections.get())
            assertEquals(4, directServer.requestsServed.get())
        } finally {
            tcpRelay.close()
            tsnetBackend.close()
            directServer.close()
        }
    }

    @Test
    fun tsnetPathRejectsCleartextAndEnforcesStrictHostnameVerification() {
        val wrongCert = generateSelfSignedCert("wrong.example.com")
        val wrongBackend = TlsEchoServer(wrongCert)
        val wrongRelay = LoopbackTcpRelay(wrongBackend.port)
        try {
            val tailnet = FakeHomeTailnet(hasHomeHost = true, resolution = HomeForwardResolution.Ready(wrongRelay.port))
            val client = routedTlsClient(tailnet, wrongCert) { NetworkLocation.WAN }

            // Cleartext HTTP off-LAN to a home service is rejected before dialing.
            try {
                client.newCall(Request.Builder().url("http://termix.example.com:8080/insecure").build()).execute()
                fail("Expected cleartext off-LAN home request to be rejected")
            } catch (e: HomeRouteUnavailableException) {
                // Only this type keeps its words on the way to the user.
                assertEquals(HomeRouteRouter.CLEARTEXT_REJECTED_MESSAGE, e.message)
            }
            assertEquals(0, wrongRelay.acceptedConnections.get())

            // Wrong-hostname TLS certificate over tsnet MUST fail hostname verification.
            try {
                client.newCall(Request.Builder().url("https://termix.example.com:8443/bad-cert").build()).execute()
                fail("Expected SSLPeerUnverifiedException when cert SAN does not match termix.example.com")
            } catch (_: SSLPeerUnverifiedException) {
                // Expected: hostname verification stayed strict.
            }
            assertEquals(1, wrongRelay.acceptedConnections.get())
        } finally {
            wrongRelay.close()
            wrongBackend.close()
        }
    }

    private fun routedTlsClient(
        tailnet: FakeHomeTailnet,
        cert: CertBundle,
        location: () -> NetworkLocation,
    ): OkHttpClient {
        val router = HomeRouteRouter(
            hostsProvider = { homeHosts },
            locationProvider = location,
            ensureLocationChecked = location,
            tailnet = tailnet,
        )
        val loopbackDns = Dns { listOf(InetAddress.getLoopbackAddress()) }
        return OkHttpClient.Builder()
            .dns(HomeRoutingDns(router, systemDns = loopbackDns))
            .socketFactory(HomeRoutingSocketFactory { router.currentTsnetPort() })
            .addInterceptor(HomeRoutingInterceptor(router))
            .sslSocketFactory(cert.clientSslContext.socketFactory, cert.trustManager)
            .build()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun failedHomeCheck_fallsBackForTermixAndAuthentik_andFailsOthersWithReason() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeTailnetBackend(reportedState = "Running")
        backend.checkBehavior = { "name_not_found" }
        val node = TailnetNode(
            host = "pc.example.ts.net",
            homeHost = "proxy.example.ts.net",
            stateDir = File("."),
            scope = backgroundScope,
            backend = backend,
            ioDispatcher = dispatcher,
            pollIntervalMs = 10_000L,
            clockMs = { testScheduler.currentTime },
        )
        node.ensureStarted()
        testScheduler.runCurrent()
        val router = HomeRouteRouter(
            hostsProvider = { homeHosts },
            locationProvider = { NetworkLocation.WAN },
            ensureLocationChecked = { NetworkLocation.WAN },
            tailnet = node,
        )

        assertEquals(ResolvedHomeRoute.PublicFallback, router.resolveForHost("termix.example.com"))
        assertEquals(ResolvedHomeRoute.PublicFallback, router.resolveForHost("auth.example.com"))
        val prometheus = router.resolveForHost("prometheus.example.com")
        assertTrue(prometheus is ResolvedHomeRoute.Unavailable)
        val reason = (prometheus as ResolvedHomeRoute.Unavailable).reason
        assertTrue(reason.contains("name not found", ignoreCase = true))
        assertFalse(reason.contains("proxy.example.ts.net"))
        assertFalse(reason.contains("192.0.2"))
        assertEquals(prometheus, router.resolveForHost("grafana.example.com"))
        assertEquals(prometheus, router.resolveForHost("house.example.com"))
        assertEquals(ResolvedHomeRoute.Direct, router.resolveForHost("jellyfin.example.com"))
        assertEquals(HomeRelayFailure.NAME_NOT_FOUND, node.state.value.homeFailure)
        // Every host shares the single failed check inside the cooldown.
        assertEquals(1, backend.checkCalls.get())
    }
}
