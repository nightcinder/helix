package com.onyxlens.helix.tailnet

import com.onyxlens.helix.api.termixNetworkMessage
import com.onyxlens.helix.house.BridgeHouseSource
import com.onyxlens.helix.house.HouseState
import com.onyxlens.helix.ui.panels.NetworkLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class HomeRoutingFallbackTest {

    private val homeHosts = HomeServiceHosts.fromUrls(
        termixUrl = "https://termix.example.com",
        authentikUrl = "https://auth.example.com",
        prometheusUrl = "https://prometheus.example.com",
        grafanaUrl = "https://grafana.example.com",
        houseUrl = "https://house.example.com",
    )

    @Test
    fun okHttpTlsAndWebSocket_switchFromPublicRouteToTsnet_andBackOnFailedRelayDial() {
        val cert = generateSelfSignedCert("termix.example.com")
        val publicServer = TlsEchoServer(cert)
        val tsnetServer = TlsEchoServer(cert)
        val relay = LoopbackTcpRelay(tsnetServer.port)
        try {
            val tailnet = FakeHomeTailnet(
                hasHomeHost = true,
                resolution = HomeForwardResolution.Unavailable(homeUnavailableMessage(HomeRelayFailure.TIMED_OUT)),
            )
            val router = HomeRouteRouter(
                hostsProvider = { homeHosts },
                locationProvider = { NetworkLocation.WAN },
                ensureLocationChecked = { NetworkLocation.WAN },
                tailnet = tailnet,
            )
            val loopbackDns = Dns { listOf(InetAddress.getLoopbackAddress()) }
            val client = OkHttpClient.Builder()
                .dns(HomeRoutingDns(router, systemDns = loopbackDns))
                .socketFactory(HomeRoutingSocketFactory { router.currentTsnetPort() })
                .addInterceptor(HomeRoutingInterceptor(router))
                .sslSocketFactory(cert.clientSslContext.socketFactory, cert.trustManager)
                .build()
            val urlBase = "https://termix.example.com:${publicServer.port}"
            val wsBase = "wss://termix.example.com:${publicServer.port}"

            val expectedHost = "termix.example.com:${publicServer.port}"

            // Failed check: Termix uses public HTTPS and WSS.
            assertHomeHttpAndWs(client, urlBase, wsBase, "public", expectedHost)
            assertEquals(2, publicServer.requestsServed.get())
            assertEquals(0, tsnetServer.requestsServed.get())
            assertEquals(0, relay.acceptedConnections.get())

            // Good check: new connections go through the loopback relay to the tsnet backend.
            tailnet.resolution = HomeForwardResolution.Ready(relay.port)
            client.connectionPool.evictAll()
            assertHomeHttpAndWs(client, urlBase, wsBase, "tsnet", expectedHost)
            assertEquals(2, publicServer.requestsServed.get())
            assertEquals(2, tsnetServer.requestsServed.get())
            assertEquals(2, relay.acceptedConnections.get())

            // The host went away: relay dial fails -> interceptor shows the home relay reason.
            tailnet.relayFailureMessage = homeUnavailableMessage(HomeRelayFailure.CONNECTION_REFUSED)
            tsnetServer.close()
            client.connectionPool.evictAll()
            val error = assertThrows(IOException::class.java) {
                client.newCall(Request.Builder().url("$urlBase/vanished").build()).execute()
            }
            assertTrue(error is HomeRouteUnavailableException)
            val refusedMessage = homeUnavailableMessage(HomeRelayFailure.CONNECTION_REFUSED)
            assertEquals(refusedMessage, error.message)
            assertTrue(error.message.orEmpty().contains("connection refused", ignoreCase = true))
            assertFalse(error.message.orEmpty().contains("termix.example.com"))
            assertFalse(error.message.orEmpty().contains("192.0.2"))

            // New connections use the public fallback again.
            client.connectionPool.evictAll()
            client.newCall(Request.Builder().url("$urlBase/fallback").build()).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            assertEquals(3, publicServer.requestsServed.get())
        } finally {
            relay.close()
            tsnetServer.close()
            publicServer.close()
        }
    }


    @Test
    fun publicFallbackAlsoFails_showsPresentTermixErrorWithoutLooping() {
        val cert = generateSelfSignedCert("termix.example.com")
        val deadPort = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val reason = homeUnavailableMessage(HomeRelayFailure.TIMED_OUT)
        val tailnet = FakeHomeTailnet(hasHomeHost = true, resolution = HomeForwardResolution.Unavailable(reason))
        val router = HomeRouteRouter(
            hostsProvider = { homeHosts },
            locationProvider = { NetworkLocation.WAN },
            ensureLocationChecked = { NetworkLocation.WAN },
            tailnet = tailnet,
        )
        val lookups = AtomicInteger(0)
        val systemDns = Dns {
            lookups.incrementAndGet()
            listOf(InetAddress.getLoopbackAddress())
        }
        val client = OkHttpClient.Builder()
            .dns(HomeRoutingDns(router, systemDns = systemDns))
            .socketFactory(HomeRoutingSocketFactory { router.currentTsnetPort() })
            .addInterceptor(HomeRoutingInterceptor(router))
            .sslSocketFactory(cert.clientSslContext.socketFactory, cert.trustManager)
            .retryOnConnectionFailure(false)
            .build()
        val error = assertThrows(IOException::class.java) {
            client.newCall(Request.Builder().url("https://termix.example.com:$deadPort/x").build()).execute()
        }
        assertFalse(error is HomeRouteUnavailableException)
        assertTrue("expected connection failure, got $error", error is ConnectException)
        assertEquals("Could not reach Termix", termixNetworkMessage(error))
        assertEquals(1, lookups.get())
        assertEquals(0, tailnet.startedCount)
    }


    @Test
    fun relayClearedBetweenDnsAndSocket_failsWithClearReason_andNextTryRecovers() {
        val cert = generateSelfSignedCert("termix.example.com")
        val backend = TlsEchoServer(cert)
        val firstRelay = LoopbackTcpRelay(backend.port)
        val secondRelay = LoopbackTcpRelay(backend.port)
        try {
            val tailnet = FakeHomeTailnet(
                hasHomeHost = true,
                resolution = HomeForwardResolution.Ready(firstRelay.port),
            )
            val router = HomeRouteRouter(
                hostsProvider = { homeHosts },
                locationProvider = { NetworkLocation.WAN },
                ensureLocationChecked = { NetworkLocation.WAN },
                tailnet = tailnet,
            )
            val loopbackDns = Dns { listOf(InetAddress.getLoopbackAddress()) }
            val dns = HomeRoutingDns(router, systemDns = loopbackDns)
            val sentinel = dns.lookup("termix.example.com").single()
            assertTrue(TsnetSentinel.isSentinel(sentinel))

            // Network change clears and stops the relay between DNS lookup and socket connect.
            tailnet.resolution = HomeForwardResolution.Unavailable(TailnetNode.NEEDS_LOGIN_MESSAGE)
            firstRelay.close()
            val socket = HomeRoutingSocketFactory { router.currentTsnetPort() }.createSocket()
            val error = assertThrows(HomeRouteUnavailableException::class.java) {
                socket.connect(InetSocketAddress(sentinel, 443))
            }
            val message = error.message.orEmpty()
            assertTrue(message.isNotBlank())
            assertFalse(message.contains("termix.example.com"))
            assertFalse(message.contains("127.0.0.1"))

            // The next attempt resolves again after a new relay opens and succeeds.
            tailnet.resolution = HomeForwardResolution.Ready(secondRelay.port)
            val client = OkHttpClient.Builder()
                .dns(HomeRoutingDns(router, systemDns = loopbackDns))
                .socketFactory(HomeRoutingSocketFactory { router.currentTsnetPort() })
                .addInterceptor(HomeRoutingInterceptor(router))
                .sslSocketFactory(cert.clientSslContext.socketFactory, cert.trustManager)
                .build()
            client.newCall(Request.Builder().url("https://termix.example.com:${backend.port}/recovered").build())
                .execute()
                .use { resp ->
                    assertEquals(200, resp.code)
                    assertEquals(
                        "sni=termix.example.com host=termix.example.com:${backend.port}",
                        resp.body.string(),
                    )
                }
            assertEquals(1, secondRelay.acceptedConnections.get())
        } finally {
            firstRelay.close()
            secondRelay.close()
            backend.close()
        }
    }


    @Test
    fun tsnetOnlyServiceUnavailable_failsWithHomeReasonNoAddress() {
        val reason = homeUnavailableMessage(HomeRelayFailure.NAME_NOT_FOUND)
        val tailnet = FakeHomeTailnet(hasHomeHost = true, resolution = HomeForwardResolution.Unavailable(reason))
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
        val error = assertThrows(IOException::class.java) {
            client.newCall(Request.Builder().url("https://prometheus.example.com/api/v1/query").build()).execute()
        }
        assertTrue("got ${error.javaClass}: ${error.message}", error is HomeRouteUnavailableException)
        assertEquals(reason, error.message)
        assertEquals(reason, termixNetworkMessage(error))
        assertFalse(error.message.orEmpty().contains("prometheus.example.com"))
    }


    @Test
    fun houseUnreachable_carriesHomeReasonWithoutAddress() {
        val reason = homeUnavailableMessage(HomeRelayFailure.TIMED_OUT)
        val client = OkHttpClient.Builder()
            .dns { throw HomeRouteUnavailableException(reason) }
            .build()
        val scope = CoroutineScope(SupervisorJob())
        try {
            val source = BridgeHouseSource(
                baseUrl = "https://house.example.com",
                client = client,
                signedIn = flowOf(true),
                scope = scope,
                reconnectDelaysMs = listOf(60_000L),
            )
            val down = runBlocking {
                withTimeout(5_000) {
                    source.state.first { it is HouseState.Unreachable } as HouseState.Unreachable
                }
            }
            assertEquals(reason, down.reason)
            assertFalse(down.reason.orEmpty().contains("house.example.com"))
        } finally {
            scope.cancel()
            client.dispatcher.executorService.shutdown()
        }
    }

    private fun assertHomeHttpAndWs(
        client: OkHttpClient,
        urlBase: String,
        wsBase: String,
        label: String,
        expectedHost: String,
    ) {
        client.newCall(Request.Builder().url("$urlBase/$label").build()).execute().use { resp ->
            assertEquals(200, resp.code)
            assertEquals("sni=termix.example.com host=$expectedHost", resp.body.string())
        }
        assertWsOpens(client, "$wsBase/$label-ws", "$label-ws")
    }

    private fun assertWsOpens(client: OkHttpClient, url: String, label: String) {
        val opened = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        val ws = client.newWebSocket(
            Request.Builder().url(url).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened.countDown()
                    webSocket.close(1000, "done")
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    failure.set(t)
                    opened.countDown()
                }
            },
        )
        assertTrue("$label WS handshake timed out", opened.await(5, TimeUnit.SECONDS))
        assertEquals("$label WS failed: ${failure.get()}", null, failure.get())
        ws.cancel()
    }
}
