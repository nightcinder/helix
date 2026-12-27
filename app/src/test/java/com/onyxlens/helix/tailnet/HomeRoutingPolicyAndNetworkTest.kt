package com.onyxlens.helix.tailnet

import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.monitoring.DiunLogAlertSource
import com.onyxlens.helix.monitoring.GrafanaAlertsClient
import com.onyxlens.helix.monitoring.MonitoringRepositoryImpl
import com.onyxlens.helix.monitoring.PrometheusApiClient
import com.onyxlens.helix.ui.panels.NetworkLocation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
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

    private class FakeHomeTailnet(
        override val hasHomeHost: Boolean = true,
        var resolution: HomeForwardResolution = HomeForwardResolution.Ready(0),
    ) : HomeTailnetAccess {
        override val state: StateFlow<TailnetStatus> = MutableStateFlow(TailnetStatus(state = "Running"))
        var startedCount = 0

        override fun ensureStarted(retryOnError: Boolean) {
            startedCount++
        }

        override fun awaitHomeForwardPort(timeoutMs: Long): HomeForwardResolution = resolution

        override val currentHomeForwardPort: Int?
            get() = (resolution as? HomeForwardResolution.Ready)?.localPort

        override fun onNetworkChanged() = Unit
    }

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
            val wsFailure = AtomicReference<Throwable?>(null)
            val wsUrl = "wss://termix.example.com:${directFallback.port}/plugin-ws/ssh-terminal/terminal"
            val ws = client.newWebSocket(
                Request.Builder().url(wsUrl).build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        wsOpened.countDown()
                        webSocket.close(1000, "done")
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        wsFailure.set(t)
                        wsOpened.countDown()
                    }
                },
            )
            assertTrue("WSS handshake timed out", wsOpened.await(5, TimeUnit.SECONDS))
            assertEquals("WSS failed: ${wsFailure.get()}", null, wsFailure.get())
            assertEquals("termix.example.com", goodBackend.lastSni.get())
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

    private data class CertBundle(
        val serverSslContext: SSLContext,
        val clientSslContext: SSLContext,
        val trustManager: X509TrustManager,
    )

    private fun generateSelfSignedCert(vararg dnsNames: String): CertBundle {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val subject = X500Name("CN=${dnsNames.first()}")
        val builder = JcaX509v3CertificateBuilder(
            subject,
            BigInteger.valueOf(now),
            Date(now - 60_000L),
            Date(now + 86_400_000L),
            subject,
            keyPair.public,
        )
        val san = GeneralNames(dnsNames.map { GeneralName(GeneralName.dNSName, it) }.toTypedArray())
        builder.addExtension(Extension.subjectAlternativeName, false, san)
        val signer = JcaContentSignerBuilder("SHA256WithRSA").build(keyPair.private)
        val cert: X509Certificate = JcaX509CertificateConverter().getCertificate(builder.build(signer))

        val password = "changeit".toCharArray()
        val serverKs = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, password)
            setKeyEntry("server", keyPair.private, password, arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(serverKs, password)
        }
        val serverCtx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }

        val clientKs = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, password)
            setCertificateEntry("ca", cert)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(clientKs)
        }
        val tm = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        val clientCtx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
        return CertBundle(serverCtx, clientCtx, tm)
    }

    /** Minimal TLS HTTP/1.1 + WebSocket-upgrade test server that captures TLS SNI and Host headers. */
    private class TlsEchoServer(bundle: CertBundle) : AutoCloseable {
        private val serverSocket = bundle.serverSslContext.serverSocketFactory
            .createServerSocket(0, 16, InetAddress.getLoopbackAddress()) as SSLServerSocket
        val port: Int = serverSocket.localPort
        val requestsServed = AtomicInteger(0)
        val lastSni = AtomicReference<String?>(null)
        @Volatile
        private var closed = false

        private val acceptThread = Thread {
            while (!closed) {
                val client = try {
                    serverSocket.accept() as SSLSocket
                } catch (_: IOException) {
                    break
                }
                Thread { handleClient(client) }.apply { isDaemon = true }.start()
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun handleClient(socket: SSLSocket) {
            socket.use { s ->
                try {
                    s.startHandshake()
                    val sni = (s.session as? ExtendedSSLSession)
                        ?.requestedServerNames
                        ?.filterIsInstance<SNIHostName>()
                        ?.firstOrNull()
                        ?.asciiName
                    lastSni.set(sni)
                    val reader = BufferedReader(InputStreamReader(s.inputStream))
                    val requestLine = reader.readLine() ?: return
                    val headers = linkedMapOf<String, String>()
                    generateSequence { reader.readLine() }
                        .takeWhile { it.isNotEmpty() }
                        .forEach { line ->
                            val idx = line.indexOf(':')
                            if (idx > 0) {
                                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                            }
                        }
                    requestsServed.incrementAndGet()
                    val wsKey = headers["sec-websocket-key"]
                    val out = s.outputStream
                    if (wsKey != null && requestLine.startsWith("GET ")) {
                        val accept = Base64.getEncoder().encodeToString(
                            MessageDigest.getInstance("SHA-1")
                                .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
                        )
                        val upgrade = listOf(
                            "HTTP/1.1 101 Switching Protocols",
                            "Upgrade: websocket",
                            "Connection: Upgrade",
                            "Sec-WebSocket-Accept: $accept",
                        ).joinToString("\r\n", postfix = "\r\n\r\n")
                        out.write(upgrade.toByteArray())
                        out.flush()
                        // Hold open briefly until client closes.
                        s.soTimeout = 1_000
                        runCatching { s.inputStream.read() }
                    } else {
                        val body = "sni=$sni host=${headers["host"]}".toByteArray()
                        val resp = listOf(
                            "HTTP/1.1 200 OK",
                            "Content-Length: ${body.size}",
                            "Connection: close",
                        ).joinToString("\r\n", postfix = "\r\n\r\n")
                        out.write(resp.toByteArray())
                        out.write(body)
                        out.flush()
                    }
                } catch (_: IOException) {
                    // Handshake rejection (expected in wrong-cert test) or client close.
                }
            }
        }

        override fun close() {
            closed = true
            runCatching { serverSocket.close() }
            acceptThread.interrupt()
        }
    }

    /** Raw L4 TCP loopback relay mirroring tsnet/forward.go's TCP byte pipe. */
    private class LoopbackTcpRelay(private val targetPort: Int) : AutoCloseable {
        private val serverSocket = ServerSocket(0, 16, InetAddress.getLoopbackAddress())
        val port: Int = serverSocket.localPort
        val acceptedConnections = AtomicInteger(0)
        @Volatile
        private var closed = false

        private val acceptThread = Thread {
            while (!closed) {
                val local = try {
                    serverSocket.accept()
                } catch (_: IOException) {
                    break
                }
                acceptedConnections.incrementAndGet()
                Thread { pipe(local) }.apply { isDaemon = true }.start()
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun pipe(local: Socket) {
            local.use { l ->
                val remote = try {
                    Socket(InetAddress.getLoopbackAddress(), targetPort)
                } catch (_: IOException) {
                    return
                }
                remote.use { r ->
                    val t = Thread {
                        runCatching { l.inputStream.copyTo(r.outputStream) }
                        runCatching { r.shutdownOutput() }
                    }.apply { isDaemon = true; start() }
                    runCatching { r.inputStream.copyTo(l.outputStream) }
                    runCatching { l.shutdownOutput() }
                    t.join(1_000)
                }
            }
        }

        override fun close() {
            closed = true
            runCatching { serverSocket.close() }
            acceptThread.interrupt()
        }
    }
}
