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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class)
class HomeNetworkLifecycleTest {

    @Test
    fun appStartOffLan_startsTsnetAndOpensHomeForwardAutomatically() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeTailnetBackend(reportedState = "Running")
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
        val backend = FakeTailnetBackend(reportedState = "Running")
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
        val backend = FakeTailnetBackend(reportedState = "Running")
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
        val loginBackend = FakeTailnetBackend(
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

        val errBackend = FakeTailnetBackend(failStart = true)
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

    @Test
    fun coldStartFailure_retriesAfterCooldown_andIsNotBlockedUntilNetworkEvent() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeTailnetBackend(failStart = true)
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
        val backend = FakeTailnetBackend(failStart = true)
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

    @Test
    fun homeCheckFailure_reportsReason_blocksFor30s_andRechecksWithoutARequest() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeTailnetBackend(reportedState = "Running")
        backend.checkBehavior = { call -> if (call == 1) "timed_out" else "" }
        val node = TailnetNode(
            host = "pc.example.ts.net",
            homeHost = "proxy.example.ts.net",
            stateDir = File("."),
            scope = backgroundScope,
            backend = backend,
            ioDispatcher = dispatcher,
            pollIntervalMs = 10_000L,
            clockMs = { testScheduler.currentTime },
            homeRecheckCooldownMs = 30_000L,
        )
        node.ensureStarted()
        testScheduler.runCurrent()

        val first = node.awaitHomeForwardPort(timeoutMs = 0L)
        assertTrue(first is HomeForwardResolution.Unavailable)
        val firstMessage = (first as HomeForwardResolution.Unavailable).reason
        assertTrue(firstMessage.contains("Tailscale is signed in", ignoreCase = true))
        assertTrue(firstMessage.contains("timed out", ignoreCase = true))
        assertFalse(firstMessage.contains("proxy.example.ts.net"))
        assertFalse(firstMessage.contains("192.0.2"))
        assertEquals(HomeRelayFailure.TIMED_OUT, node.state.value.homeFailure)
        assertEquals(1, backend.checkCalls.get())
        assertEquals(listOf("proxy.example.ts.net" to 443), backend.checkedHosts.toList())

        // Inside the 30 s cooldown no new check runs.
        testScheduler.advanceTimeBy(29_000L)
        testScheduler.runCurrent()
        val again = node.awaitHomeForwardPort(timeoutMs = 0L)
        assertTrue(again is HomeForwardResolution.Unavailable)
        assertEquals(1, backend.checkCalls.get())

        // After 30 s a background check runs without a request and clears the failure.
        testScheduler.advanceTimeBy(1_000L)
        testScheduler.runCurrent()
        assertEquals(2, backend.checkCalls.get())
        assertNull(node.state.value.homeFailure)
        assertTrue(node.awaitHomeForwardPort(timeoutMs = 0L) is HomeForwardResolution.Ready)
        assertEquals(2, backend.checkCalls.get())
    }

    @Test
    fun homeCheckNameNotFound_reportsNameNotFoundWithoutAddress() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeTailnetBackend(reportedState = "Running")
        backend.checkBehavior = { "name_not_found" }
        val node = TailnetNode(
            host = "",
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

        val result = node.awaitHomeForwardPort(timeoutMs = 0L)
        assertTrue(result is HomeForwardResolution.Unavailable)
        val message = (result as HomeForwardResolution.Unavailable).reason
        assertTrue(message.contains("name not found", ignoreCase = true))
        assertFalse(message.contains("proxy.example.ts.net"))
        assertFalse(message.contains("192.0.2"))
        assertEquals(HomeRelayFailure.NAME_NOT_FOUND, node.state.value.homeFailure)
    }

    @Test
    fun homeCheck_connectionRefusedAndOther_reachTheRightReasonClass() = runTest {
        for ((key, expected) in listOf(
            "connection_refused" to HomeRelayFailure.CONNECTION_REFUSED,
            "other" to HomeRelayFailure.OTHER,
            "something_new" to HomeRelayFailure.OTHER,
        )) {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val backend = FakeTailnetBackend(reportedState = "Running")
            backend.checkBehavior = { key }
            val node = TailnetNode(
                host = "",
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
            val result = node.awaitHomeForwardPort(timeoutMs = 0L)
            assertTrue("$key: $result", result is HomeForwardResolution.Unavailable)
            assertEquals(expected, node.state.value.homeFailure)
            assertTrue((result as HomeForwardResolution.Unavailable).reason.contains(expected.words, ignoreCase = true))
        }
    }

    @Test
    fun nodeStopsOrNeedsLoginDuringCheck_presentsNodeUnavailable_notHomeFailure() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeTailnetBackend(reportedState = "Running")
        backend.checkBehavior = {
            backend.reportedState = "NeedsLogin"
            backend.reportedLoginUrl = "https://login.example.com/a/1"
            "timed_out"
        }
        val node = TailnetNode(
            host = "",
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

        assertEquals(
            HomeForwardResolution.Unavailable(TailnetNode.NEEDS_LOGIN_MESSAGE),
            node.awaitHomeForwardPort(timeoutMs = 0L),
        )
        assertNull(node.state.value.homeFailure)
        assertEquals(1, backend.checkCalls.get())

        // The present sign-in path is used and no home recheck is scheduled.
        testScheduler.advanceTimeBy(40_000L)
        testScheduler.runCurrent()
        assertEquals("NeedsLogin", node.state.value.state)
        assertEquals("https://login.example.com/a/1", node.state.value.loginUrl)
        assertEquals(1, backend.checkCalls.get())
    }

    @Test
    fun networkChangeDuringCheck_discardsOldResult_andRunsNewCheckOnNewRelay() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeTailnetBackend(reportedState = "Running")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        backend.checkBehavior = { call ->
            if (call == 1) {
                started.countDown()
                assertTrue("check was not released", release.await(5, TimeUnit.SECONDS))
                "name_not_found"
            } else {
                ""
            }
        }
        val node = TailnetNode(
            host = "",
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

        val result = AtomicReference<HomeForwardResolution>()
        val worker = Thread { result.set(node.awaitHomeForwardPort(timeoutMs = 0L)) }.apply { start() }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val firstPort = requireNotNull(node.currentHomeForwardPort)
        node.onNetworkChanged()
        release.countDown()
        worker.join(5_000)
        assertFalse(worker.isAlive)

        assertTrue("old result must be thrown away: ${result.get()}", result.get() is HomeForwardResolution.Ready)
        assertEquals(2, backend.checkCalls.get())
        assertTrue(backend.stoppedForwards.contains("tcp" to firstPort))
        val secondPort = requireNotNull(node.currentHomeForwardPort)
        assertTrue(secondPort != firstPort)
        assertNull(node.state.value.homeFailure)
    }

    @Test
    fun simultaneousCallers_shareOneCheck() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeTailnetBackend(reportedState = "Running")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        backend.checkBehavior = {
            started.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS))
            ""
        }
        val node = TailnetNode(
            host = "",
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

        val results = listOf(
            AtomicReference<HomeForwardResolution>(),
            AtomicReference<HomeForwardResolution>(),
        )
        val callers = results.map { ref ->
            Thread { ref.set(node.awaitHomeForwardPort(timeoutMs = 0L)) }.apply { start() }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (callers.none { it.state == Thread.State.WAITING || it.state == Thread.State.TIMED_WAITING } &&
            System.nanoTime() < deadline
        ) {
            Thread.sleep(10)
        }
        assertEquals(1, backend.checkCalls.get())
        release.countDown()
        callers.forEach { it.join(5_000) }
        callers.forEach { assertFalse(it.isAlive) }
        assertEquals(1, backend.checkCalls.get())
        results.forEach { assertTrue(it.get() is HomeForwardResolution.Ready) }
    }

    @Test
    fun failedRelayDialAfterGoodCheck_marksFailed_andRechecksAfter30s() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeTailnetBackend(reportedState = "Running")
        val node = TailnetNode(
            host = "",
            homeHost = "proxy.example.ts.net",
            stateDir = File("."),
            scope = backgroundScope,
            backend = backend,
            ioDispatcher = dispatcher,
            pollIntervalMs = 10_000L,
            clockMs = { testScheduler.currentTime },
            homeRecheckCooldownMs = 30_000L,
        )
        node.ensureStarted()
        testScheduler.runCurrent()
        val ready = node.awaitHomeForwardPort(timeoutMs = 0L)
        assertTrue(ready is HomeForwardResolution.Ready)
        val port = (ready as HomeForwardResolution.Ready).localPort
        assertNull(node.state.value.homeFailure)

        // The host answers the check, then a relay dial fails.
        backend.recordDialFailure("tcp", port, "connection_refused")
        val afterFailure = node.awaitHomeForwardPort(timeoutMs = 0L)
        assertTrue(afterFailure is HomeForwardResolution.Unavailable)
        val failureReason = (afterFailure as HomeForwardResolution.Unavailable).reason
        assertTrue(failureReason.contains("connection refused", ignoreCase = true))
        assertEquals(HomeRelayFailure.CONNECTION_REFUSED, node.state.value.homeFailure)
        assertEquals(1, backend.checkCalls.get())

        // Within 30 s the failure is used at once without a new check.
        assertTrue(node.awaitHomeForwardPort(timeoutMs = 0L) is HomeForwardResolution.Unavailable)
        assertEquals(1, backend.checkCalls.get())

        // After 30 s the host is back and new connections use tsnet again.
        testScheduler.advanceTimeBy(30_000L)
        testScheduler.runCurrent()
        assertEquals(2, backend.checkCalls.get())
        assertNull(node.state.value.homeFailure)
        assertTrue(node.awaitHomeForwardPort(timeoutMs = 0L) is HomeForwardResolution.Ready)
    }

    @Test
    fun noteHomeRelayFailure_marksFailedOnce_andRefusedPeerDoesNot() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeTailnetBackend(reportedState = "Running")
        val node = TailnetNode(
            host = "",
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
        val ready = node.awaitHomeForwardPort(timeoutMs = 0L) as HomeForwardResolution.Ready

        // A refused peer (another app) is not a dial failure, so nothing changes.
        assertNull(node.noteHomeRelayFailure())
        assertNull(node.state.value.homeFailure)

        backend.recordDialFailure("tcp", ready.localPort, "timed_out")
        val message = node.noteHomeRelayFailure()
        assertNotNull(message)
        assertTrue(message!!.contains("timed out", ignoreCase = true))
        assertEquals(HomeRelayFailure.TIMED_OUT, node.state.value.homeFailure)
        // The same failure is not reported twice.
        assertNull(node.noteHomeRelayFailure())
    }

    @Test
    fun networkChange_andNodeRunningAgain_clearFailedCheckAndCheckAtOnce() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val backend = FakeTailnetBackend(reportedState = "Running")
        backend.checkBehavior = { call -> if (call == 1) "timed_out" else "" }
        val node = TailnetNode(
            host = "",
            homeHost = "proxy.example.ts.net",
            stateDir = File("."),
            scope = backgroundScope,
            backend = backend,
            ioDispatcher = dispatcher,
            pollIntervalMs = 10_000L,
            clockMs = { testScheduler.currentTime },
            homeRecheckCooldownMs = 30_000L,
        )
        node.ensureStarted()
        testScheduler.runCurrent()
        assertTrue(node.awaitHomeForwardPort(timeoutMs = 0L) is HomeForwardResolution.Unavailable)
        assertEquals(1, backend.checkCalls.get())

        // A network change clears the failed state and allows an immediate check.
        node.onNetworkChanged()
        assertNull(node.state.value.homeFailure)
        val afterNetwork = node.awaitHomeForwardPort(timeoutMs = 0L)
        assertTrue(afterNetwork is HomeForwardResolution.Ready)
        assertEquals(2, backend.checkCalls.get())

        // Fail again, then make the node stop and become Running again before the 30 s cooldown.
        backend.checkBehavior = { "timed_out" }
        node.onNetworkChanged()
        assertTrue(node.awaitHomeForwardPort(timeoutMs = 0L) is HomeForwardResolution.Unavailable)
        assertEquals(3, backend.checkCalls.get())
        backend.reportedState = "NeedsLogin"
        testScheduler.advanceTimeBy(10_000L)
        testScheduler.runCurrent()
        assertEquals("NeedsLogin", node.state.value.state)
        backend.reportedState = "Running"
        backend.checkBehavior = { "" }
        testScheduler.advanceTimeBy(10_000L)
        testScheduler.runCurrent()
        assertEquals("Running", node.state.value.state)
        val recovered = node.awaitHomeForwardPort(timeoutMs = 0L)
        assertTrue(recovered is HomeForwardResolution.Ready)
        assertEquals(4, backend.checkCalls.get())
        assertNull(node.state.value.homeFailure)
    }

    @Test
    fun homeCheckTimeoutConstant_isFiveSeconds() {
        assertEquals(5_000L, TailnetNode.HOME_CHECK_TIMEOUT_MS)
    }
}
