package com.onyxlens.helix.tailnet

import com.onyxlens.helix.ui.panels.NetworkLocation
import com.onyxlens.helix.ui.panels.NetworkLocationClassifier
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class HomeNetworkLifecycleTest {

    private class FakeBackend(
        var reportedState: String = "Running",
        var reportedLoginUrl: String = "",
        var failStart: Boolean = false,
    ) : TailnetBackend {
        val starts = AtomicInteger(0)
        val stops = AtomicInteger(0)
        val networkNotifications = AtomicInteger(0)
        val openedForwards = mutableListOf<Triple<String, String, Int>>()
        val stoppedForwards = mutableListOf<Pair<String, Int>>()
        private val nextPort = AtomicInteger(45_000)

        override fun start(stateDir: String, hostname: String) {
            starts.incrementAndGet()
            if (failStart) throw IOException("node start boom")
        }

        override fun state(): String = reportedState

        override fun loginUrl(): String = reportedLoginUrl

        override fun forward(protocol: String, localPort: Int, remoteHost: String, remotePort: Int): Int {
            val assigned = if (localPort == 0) nextPort.incrementAndGet() else localPort
            openedForwards += Triple(protocol, remoteHost, remotePort)
            return assigned
        }

        override fun stopForward(protocol: String, port: Int) {
            stoppedForwards += protocol to port
        }

        override fun notifyNetworkChange() {
            networkNotifications.incrementAndGet()
        }

        override fun stop() {
            stops.incrementAndGet()
        }
    }

    @Test
    fun appStartOffLan_startsTsnetAndOpensHomeForwardAutomatically() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeBackend(reportedState = "Running")
        val node = TailnetNode(
            host = "pc.example.ts.net",
            homeHost = "proxy.example.ts.net",
            stateDir = File("."),
            scope = backgroundScope,
            backend = backend,
            ioDispatcher = dispatcher,
            pollIntervalMs = 10_000L,
        )
        val changes = MutableSharedFlow<NetworkChangeEvent>(extraBufferCapacity = 8)
        val monitor = HomeNetworkMonitor(
            classifierProvider = {
                NetworkLocationClassifier(
                    hosts = listOf("termix.example.com"),
                    resolver = { listOf("203.0.113.10") },
                    dispatcher = dispatcher,
                )
            },
            networkChanges = changes,
            tailnet = node,
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            debounceMs = 0L,
        )

        monitor.start()
        testScheduler.runCurrent()

        assertEquals(NetworkLocation.WAN, monitor.location.value)
        assertEquals(1, backend.starts.get())
        assertEquals("Running", node.state.value.state)
        assertEquals(
            listOf(Triple("tcp", "proxy.example.ts.net", 443)),
            backend.openedForwards,
        )
        assertTrue((node.currentHomeForwardPort ?: 0) > 0)
    }

    @Test
    fun blankHomeHost_doesNotStartTsnetOffLan() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeBackend(reportedState = "Running")
        val node = TailnetNode(
            host = "pc.example.ts.net",
            homeHost = "",
            stateDir = File("."),
            scope = backgroundScope,
            backend = backend,
            ioDispatcher = dispatcher,
            pollIntervalMs = 10_000L,
        )
        val changes = MutableSharedFlow<NetworkChangeEvent>(extraBufferCapacity = 8)
        val monitor = HomeNetworkMonitor(
            classifierProvider = {
                NetworkLocationClassifier(
                    hosts = listOf("termix.example.com"),
                    resolver = { listOf("203.0.113.10") },
                    dispatcher = dispatcher,
                )
            },
            networkChanges = changes,
            tailnet = node,
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            debounceMs = 0L,
        )

        monitor.start()
        testScheduler.runCurrent()

        assertEquals(NetworkLocation.WAN, monitor.location.value)
        assertFalse(node.hasHomeHost)
        assertEquals(0, backend.starts.get())
        assertNull(node.currentHomeForwardPort)
    }

    @Test
    fun networkChanges_rerunLanDetection_evictConnections_rebindHomeForward_andReconnectTerminals() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeBackend(reportedState = "Running")
        val node = TailnetNode(
            host = "pc.example.ts.net",
            homeHost = "proxy.example.ts.net",
            stateDir = File("."),
            scope = backgroundScope,
            backend = backend,
            ioDispatcher = dispatcher,
            pollIntervalMs = 10_000L,
        )
        val changes = MutableSharedFlow<NetworkChangeEvent>(extraBufferCapacity = 8)
        var onLan = true
        val evictions = AtomicInteger(0)
        val terminalReconnects = AtomicInteger(0)
        val lanIp = listOf(10, 0, 0, 5).joinToString(".")
        val monitor = HomeNetworkMonitor(
            classifierProvider = {
                NetworkLocationClassifier(
                    hosts = listOf("termix.example.com"),
                    resolver = { if (onLan) listOf(lanIp) else throw java.net.UnknownHostException("nxdomain") },
                    dispatcher = dispatcher,
                )
            },
            networkChanges = changes,
            tailnet = node,
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            debounceMs = 0L,
            onEvictConnections = { evictions.incrementAndGet() },
            onReconnectTerminals = { terminalReconnects.incrementAndGet() },
        )

        monitor.start()
        testScheduler.runCurrent()
        assertEquals(NetworkLocation.LAN, monitor.location.value)
        assertEquals(0, backend.starts.get() + terminalReconnects.get())

        // Leave LAN (Wi-Fi -> cellular, missing public Termix record -> NXDOMAIN): starts tsnet & reconnects.
        onLan = false
        changes.emit(NetworkChangeEvent(NetworkChangeKind.CAPABILITIES_CHANGED, "cellular"))
        testScheduler.runCurrent()
        assertEquals(NetworkLocation.WAN, monitor.location.value)
        assertEquals(1, backend.starts.get())
        assertTrue(backend.networkNotifications.get() >= 1 && evictions.get() >= 1 && terminalReconnects.get() >= 1)
        val firstHomePort = requireNotNull(node.currentHomeForwardPort)

        // VPN toggles on (LAN split-horizon DNS returns): switches back to LAN, closes old forward, reconnects.
        onLan = true
        val reconnectsBeforeVpn = terminalReconnects.get()
        changes.emit(NetworkChangeEvent(NetworkChangeKind.CAPABILITIES_CHANGED, "vpn"))
        testScheduler.runCurrent()
        assertEquals(NetworkLocation.LAN, monitor.location.value)
        assertNull(node.currentHomeForwardPort)
        assertTrue(backend.stoppedForwards.contains("tcp" to firstHomePort))
        assertEquals(reconnectsBeforeVpn + 1, terminalReconnects.get())

        // Single process-scoped node: returning off-LAN reuses the same node without double-starting it.
        onLan = false
        changes.emit(NetworkChangeEvent(NetworkChangeKind.CAPABILITIES_CHANGED, "cellular"))
        testScheduler.runCurrent()
        assertEquals(NetworkLocation.WAN, monitor.location.value)
        assertEquals(1, backend.starts.get())
        assertTrue(node.awaitHomeForwardPort(timeoutMs = 100L) is HomeForwardResolution.Ready)
    }

    @Test
    fun tailnetNeedsLoginAndNodeError_reportClearUnavailableReasonsWithoutBlocking() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val loginBackend = FakeBackend(
            reportedState = "NeedsLogin",
            reportedLoginUrl = "https://login.tailscale.example/a/123",
        )
        val loginNode = TailnetNode(
            host = "",
            homeHost = "proxy.example.ts.net",
            stateDir = File("."),
            scope = backgroundScope,
            backend = loginBackend,
            ioDispatcher = dispatcher,
            pollIntervalMs = 10_000L,
        )
        loginNode.ensureStarted()
        testScheduler.runCurrent()
        assertEquals(
            HomeForwardResolution.Unavailable(TailnetNode.NEEDS_LOGIN_MESSAGE),
            loginNode.awaitHomeForwardPort(timeoutMs = 0L),
        )

        val errBackend = FakeBackend(failStart = true)
        val errNode = TailnetNode(
            host = "",
            homeHost = "proxy.example.ts.net",
            stateDir = File("."),
            scope = backgroundScope,
            backend = errBackend,
            ioDispatcher = dispatcher,
            pollIntervalMs = 10_000L,
        )
        errNode.ensureStarted()
        advanceUntilIdle()
        val res = errNode.awaitHomeForwardPort(timeoutMs = 0L)
        assertTrue(res is HomeForwardResolution.Unavailable)
        assertTrue((res as HomeForwardResolution.Unavailable).reason.contains("Tailscale", ignoreCase = true))
    }

    /** A stream that comes back by itself may go through Tailscale for a moment. Nobody asked for a sign-in then. */
    @Test
    fun aQuietCall_asksForNoSignIn_untilSomebodyWantsTheNode() = runTest {
        val login = "https://login.tailscale.example/a/123"
        val node = TailnetNode(
            host = "pc.example.ts.net",
            homeHost = "proxy.example.ts.net",
            stateDir = File("."),
            scope = backgroundScope,
            backend = FakeBackend(reportedState = "NeedsLogin", reportedLoginUrl = login),
            ioDispatcher = StandardTestDispatcher(testScheduler),
            pollIntervalMs = 10_000L,
        )
        repeat(2) { assertTrue(runCatching { node.prepareStream(quiet = true) }.isFailure) }
        assertEquals(TailnetStatus("NeedsLogin", login, loginRequests = 0, quiet = true), node.state.value)

        assertTrue(runCatching { node.prepareStream() }.isFailure)
        assertEquals(TailnetStatus("NeedsLogin", login, loginRequests = 1, quiet = false), node.state.value)
        assertTrue(runCatching { node.prepareStream(quiet = true) }.isFailure)
        assertEquals("a prompt that is open stays, and one that was closed too", 1, node.state.value.loginRequests)
    }

    @Test
    fun coldStartFailure_retriesAfterCooldown_andIsNotBlockedUntilNetworkEvent() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeBackend(failStart = true)
        var nowMs = 0L
        val node = TailnetNode(
            host = "",
            homeHost = "proxy.example.ts.net",
            stateDir = File("."),
            scope = backgroundScope,
            backend = backend,
            ioDispatcher = dispatcher,
            pollIntervalMs = 10_000L,
            clockMs = { nowMs },
            startRetryCooldownMs = 30_000L,
        )

        node.ensureStarted(retryOnError = false)
        testScheduler.runCurrent()
        assertEquals(1, backend.starts.get())
        assertTrue(node.state.value.error != null)

        // Transient failure clears. A call inside the cooldown must not start a retry storm.
        backend.failStart = false
        nowMs = 10_000L
        node.ensureStarted(retryOnError = false)
        testScheduler.runCurrent()
        assertEquals(1, backend.starts.get())

        // After the cooldown, an ordinary (non-network-event) call retries once and recovers.
        nowMs = 31_000L
        node.ensureStarted(retryOnError = false)
        testScheduler.runCurrent()
        assertEquals(2, backend.starts.get())
        assertEquals("Running", node.state.value.state)
        assertNull(node.state.value.error)
    }

    @Test
    fun foregroundRefresh_retriesFailedNodeStart_afterCooldown() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeBackend(failStart = true)
        var nowMs = 0L
        val node = TailnetNode(
            host = "",
            homeHost = "proxy.example.ts.net",
            stateDir = File("."),
            scope = backgroundScope,
            backend = backend,
            ioDispatcher = dispatcher,
            pollIntervalMs = 10_000L,
            clockMs = { nowMs },
            startRetryCooldownMs = 30_000L,
        )
        val monitor = HomeNetworkMonitor(
            classifierProvider = {
                NetworkLocationClassifier(
                    hosts = listOf("termix.example.com"),
                    resolver = { throw java.net.UnknownHostException("nxdomain") },
                    dispatcher = dispatcher,
                )
            },
            networkChanges = MutableSharedFlow<NetworkChangeEvent>(extraBufferCapacity = 8),
            tailnet = node,
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            debounceMs = 0L,
        )

        monitor.start()
        testScheduler.runCurrent()
        assertEquals(1, backend.starts.get())
        assertTrue(node.state.value.error != null)

        backend.failStart = false
        nowMs = 31_000L
        monitor.refreshNow()
        testScheduler.runCurrent()
        assertEquals(2, backend.starts.get())
        assertEquals("Running", node.state.value.state)
    }
}
