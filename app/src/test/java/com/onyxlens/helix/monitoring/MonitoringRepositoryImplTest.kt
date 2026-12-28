package com.onyxlens.helix.monitoring

import com.onyxlens.helix.TestSite
import com.onyxlens.helix.core.api.DockerApi
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.DockerActionResult
import com.onyxlens.helix.core.model.DockerComposeFile
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerLogsResult
import com.onyxlens.helix.core.model.DockerSshSession
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolDevice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class MonitoringRepositoryImplTest {
    init {
        TestSite.apply()
    }


    private lateinit var promServer: MockWebServer
    private lateinit var grafanaServer: MockWebServer

    @Before
    fun setUp() {
        promServer = MockWebServer().apply { start() }
        grafanaServer = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        promServer.shutdown()
        grafanaServer.shutdown()
    }

    private class StubDiunDockerApi(private val logs: String) : DockerApi {
        override suspend fun connectSsh(hostId: Long) = DockerSshSession(sessionId = "s-$hostId", hostId = hostId)
        override suspend fun keepaliveSsh(sessionId: String) = true
        override suspend fun listContainers(sessionId: String, all: Boolean) =
            listOf(DockerContainer(id = "diun-1", name = "/diun", state = "running"))
        override suspend fun containerAction(sessionId: String, containerId: String, action: DockerContainerAction) =
            DockerActionResult(success = true)
        override suspend fun getContainerLogs(sessionId: String, containerId: String, tail: Int) =
            DockerLogsResult(containerId = containerId, logs = logs)
        override suspend fun listStacks(sessionId: String) = emptyList<DockerStack>()
        override suspend fun getStackCompose(sessionId: String, stackName: String) = DockerComposeFile()
        override suspend fun updateStackCompose(sessionId: String, stackName: String, content: String) = DockerComposeFile()
        override suspend fun stackAction(sessionId: String, stackName: String, action: DockerStackAction) =
            DockerActionResult(success = true)
    }

    @Test
    fun refresh_offLan403OnPromAndGrafana_stillReturnsDiunAlertsAndProbesUnknownHosts(): Unit = runBlocking {
        promServer.enqueue(MockResponse().setResponseCode(403).setBody("LAN only"))
        grafanaServer.enqueue(MockResponse().setResponseCode(403).setBody("LAN only"))

        val repo = MonitoringRepositoryImpl(
            prometheusClient = PrometheusApiClient(
                client = OkHttpClient(),
                baseUrlProvider = { promServer.url("/").toString().trimEnd('/') },
            ),
            grafanaClient = GrafanaAlertsClient(
                client = OkHttpClient(),
                baseUrlProvider = { grafanaServer.url("/").toString().trimEnd('/') },
            ),
            diunSource = DiunLogAlertSource(
                StubDiunDockerApi("Mon, 23 Nov 2026 18:00:34 EST INF New image found image=ghcr.io/paperless-ngx/paperless-ngx:3.5"),
            ),
            tcpReachabilityProbe = { host, _, _ ->
                host == "192.0.2.20" // desktop reachable, server1 unreachable
            },
            clock = { 1_763_940_000_000L },
        )

        val hosts = listOf(
            TermixHost(id = 1L, name = "core", ip = "192.0.2.10", status = HostStatus.ONLINE),
            TermixHost(id = 2L, name = "desktop", ip = "192.0.2.20", status = HostStatus.UNKNOWN),
            TermixHost(id = 3L, name = "server1", ip = "192.0.2.30", status = HostStatus.UNKNOWN),
            TermixHost(id = 4L, name = "workstation", ip = "192.0.2.40", macAddress = "02:00:00:00:00:01", status = HostStatus.UNKNOWN),
        )
        val wolDevices = listOf(
            WolDevice(id = 10L, hostId = 4L, name = "workstation", macAddress = "02:00:00:00:00:01", isOnline = false),
        )

        val snapshot = repo.refresh(hosts, wolDevices).getOrThrow()

        // Honest source errors for off-LAN 403
        assertTrue(snapshot.sourceErrors.containsKey(AlertSource.PROMETHEUS))
        assertTrue(snapshot.sourceErrors.containsKey(AlertSource.GRAFANA))
        // Uptime Kuma is read through Prometheus.
        assertTrue(snapshot.sourceErrors.containsKey(AlertSource.UPTIME_KUMA))
        assertTrue(!snapshot.sourceErrors.containsKey(AlertSource.DIUN))
        assertEquals(emptySet<AlertSource>(), snapshot.sourcesNotSetUp)

        // Diun alert still surfaced!
        assertEquals(1, snapshot.alerts.size)
        assertEquals(AlertSource.DIUN, snapshot.alerts.first().source)
        assertNull(snapshot.alerts.first().targetHostId)

        // Reachability resolved for all UNKNOWN hosts
        assertEquals(true, snapshot.hostUpByKey["desktop"])
        assertEquals(false, snapshot.hostUpByKey["server1"])
        assertEquals(false, snapshot.hostUpByKey["workstation"])
        assertEquals(1_763_940_000_000L, snapshot.lastUpdatedEpochMs)
    }

    @Test
    fun sourcesWithoutAServer_areNotSetUp_ratherThanBroken(): Unit = runBlocking {
        val repo = MonitoringRepositoryImpl(
            prometheusClient = PrometheusApiClient(OkHttpClient(), { "" }),
            grafanaClient = GrafanaAlertsClient(OkHttpClient(), { " " }),
            diunSource = DiunLogAlertSource(StubDiunDockerApi(""), diunHostName = ""),
        )
        val snapshot = repo.refresh(emptyList()).getOrThrow()
        assertEquals(AlertSource.entries.toSet(), snapshot.sourcesNotSetUp)
        assertEquals(emptyMap<AlertSource, String>(), snapshot.sourceErrors)
    }

    @Test
    fun anAnswerWithAPartMissing_reachesTheSnapshot(): Unit = runBlocking {
        suspend fun refresh(up: String, promAlerts: MockResponse, rules: MockResponse): MonitoringSnapshot {
            promServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = requireNotNull(request.requestUrl)
                    if (url.encodedPath == "/api/v1/alerts") return promAlerts
                    val samples = if (url.queryParameter("query") == "up") up else ""
                    return MockResponse()
                        .setBody("""{"status":"success","data":{"resultType":"vector","result":[$samples]}}""")
                }
            }
            grafanaServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if ("alertmanager" in request.path.orEmpty()) MockResponse().setBody("[]") else rules
            }
            return MonitoringRepositoryImpl(
                prometheusClient = PrometheusApiClient(OkHttpClient(), { promServer.url("/").toString().trimEnd('/') }),
                grafanaClient = GrafanaAlertsClient(OkHttpClient(), { grafanaServer.url("/").toString().trimEnd('/') }),
                diunSource = DiunLogAlertSource(StubDiunDockerApi(""), diunHostName = ""),
            ).refresh(emptyList()).getOrThrow()
        }
        val down = MockResponse().setResponseCode(503)
        val node = """{"metric":{"instance":"core","job":"node"},"value":[1,"1"]}"""

        fun kuma(name: String, up: Int) = """{"metric":{"instance":"$name","job":"uptime-kuma"},"value":[1,"$up"]}"""
        val halfOfKuma = refresh("${kuma("a", 1)},${kuma("b", 0)}", promAlerts = down, rules = down)
        assertEquals(setOf(AlertSource.UPTIME_KUMA, AlertSource.GRAFANA), halfOfKuma.sourcesInPart)

        val partly = refresh(node, promAlerts = down, rules = down)
        assertEquals(setOf(AlertSource.PROMETHEUS, AlertSource.GRAFANA), partly.sourceErrors.keys)
        assertEquals("Prometheus gave no alerts at all", setOf(AlertSource.GRAFANA), partly.sourcesInPart)
        assertEquals(setOf(AlertSource.UPTIME_KUMA, AlertSource.DIUN), partly.sourcesNotSetUp)

        val whole = refresh(
            up = """{"metric":{"instance":"kuma","job":"kuma"},"value":[1,"1"]}""",
            promAlerts = MockResponse().setBody("""{"status":"success","data":{"alerts":[]}}"""),
            rules = MockResponse().setBody("""{"status":"success","data":{"groups":[]}}"""),
        )
        assertEquals(emptyMap<AlertSource, String>(), whole.sourceErrors)
        assertEquals(setOf(AlertSource.DIUN), whole.sourcesNotSetUp)
    }

    @Test
    fun anOlderCheckThatEndsLast_doesNotReplaceTheNewerOne(): Unit = runBlocking {
        val probing = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val repo = MonitoringRepositoryImpl(
            prometheusClient = PrometheusApiClient(OkHttpClient(), { "" }),
            grafanaClient = GrafanaAlertsClient(OkHttpClient(), { "" }),
            diunSource = DiunLogAlertSource(StubDiunDockerApi(""), diunHostName = ""),
            tcpReachabilityProbe = { _, _, _ ->
                probing.complete(Unit)
                gate.await()
                true
            },
        )
        val older = async { repo.refresh(listOf(TermixHost(id = 2L, name = "desktop", ip = "192.0.2.20"))) }
        probing.await()
        val newer = repo.refresh(emptyList()).getOrThrow()
        assertTrue("the older one still runs", repo.isLoading.value)

        gate.complete(Unit)
        older.await()
        assertEquals(newer, repo.snapshot.value)
        assertEquals(false, repo.isLoading.value)
    }

    @Test
    fun refreshWaitingForTheIoDispatcher_atSignOut_publishesNothing() = runTest {
        val pending = CompletableDeferred<Runnable>()
        val firstDispatch = AtomicBoolean(true)
        val holding = object : CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                if (firstDispatch.getAndSet(false)) {
                    pending.complete(block)
                } else {
                    Dispatchers.Default.dispatch(context, block)
                }
            }
        }
        val repo = MonitoringRepositoryImpl(
            prometheusClient = PrometheusApiClient(OkHttpClient(), { "" }),
            grafanaClient = GrafanaAlertsClient(OkHttpClient(), { " " }),
            diunSource = DiunLogAlertSource(StubDiunDockerApi(""), diunHostName = ""),
            ioDispatcher = holding,
        )
        val refresh = async(start = CoroutineStart.UNDISPATCHED) { repo.refresh(emptyList()) }
        val runIo = pending.await()
        repo.clearData()
        runIo.run()
        refresh.join()

        assertTrue(refresh.isCancelled)
        assertFalse(repo.snapshot.value.sourcesNotSetUp.isNotEmpty())
        assertEquals(MonitoringSnapshot(), repo.snapshot.value)
    }

    @Test
    fun refreshStillRunningAtClearDataPublishesNothing(): Unit = runBlocking {
        promServer.enqueue(MockResponse().setResponseCode(403))
        grafanaServer.enqueue(MockResponse().setResponseCode(403))
        val probing = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val repo = MonitoringRepositoryImpl(
            prometheusClient = PrometheusApiClient(
                client = OkHttpClient(),
                baseUrlProvider = { promServer.url("/").toString().trimEnd('/') },
            ),
            grafanaClient = GrafanaAlertsClient(
                client = OkHttpClient(),
                baseUrlProvider = { grafanaServer.url("/").toString().trimEnd('/') },
            ),
            diunSource = DiunLogAlertSource(StubDiunDockerApi(""), diunHostName = ""),
            tcpReachabilityProbe = { _, _, _ ->
                probing.complete(Unit)
                gate.await()
                true
            },
        )

        val hosts = listOf(TermixHost(id = 2L, name = "desktop", ip = "192.0.2.20"))
        val refresh = async { repo.refresh(hosts, emptyList()) }
        probing.await()
        repo.clearData()
        gate.complete(Unit)
        refresh.join()

        assertTrue(refresh.isCancelled)
        assertEquals(MonitoringSnapshot(), repo.snapshot.value)
    }

    @Test
    fun hostKeyMatcher_respectsTokenBoundariesAndClearDataClearsDiunSessions(): Unit = runBlocking {
        // "operational" contains "vcenter" substring but must NOT match server1!
        assertEquals("operational", HostKeyMatcher.canonicalKey("operational"))
        assertNull(HostKeyMatcher.knownCanonicalHostOrNull("operational"))
        assertNull(HostKeyMatcher.knownCanonicalHostOrNull("CertExpiringSoon"))

        // Delimiter-separated tokens DO match known canonical hosts
        assertEquals("server1", HostKeyMatcher.knownCanonicalHostOrNull("esxi-poller-down"))
        assertEquals("server1", HostKeyMatcher.knownCanonicalHostOrNull("vcenter.example.com:9272"))
        assertEquals("core", HostKeyMatcher.knownCanonicalHostOrNull("docker-host"))
        assertEquals("desktop", HostKeyMatcher.knownCanonicalHostOrNull("192.0.2.20"))
        assertEquals("workstation", HostKeyMatcher.knownCanonicalHostOrNull("workstation"))

        var connectCalls = 0
        var refuse = false
        val countingDockerApi = object : DockerApi {
            override suspend fun connectSsh(hostId: Long): DockerSshSession {
                connectCalls++
                if (refuse) throw TermixApiException.HttpError(500, message = "authentication failed")
                return DockerSshSession(sessionId = "s-$connectCalls", hostId = hostId)
            }
            override suspend fun keepaliveSsh(sessionId: String) = true
            override suspend fun listContainers(sessionId: String, all: Boolean) = emptyList<DockerContainer>()
            override suspend fun containerAction(sessionId: String, containerId: String, action: DockerContainerAction) =
                DockerActionResult(success = true)
            override suspend fun getContainerLogs(sessionId: String, containerId: String, tail: Int) = DockerLogsResult()
            override suspend fun listStacks(sessionId: String) = emptyList<DockerStack>()
            override suspend fun getStackCompose(sessionId: String, stackName: String) = DockerComposeFile()
            override suspend fun updateStackCompose(sessionId: String, stackName: String, content: String) = DockerComposeFile()
            override suspend fun stackAction(sessionId: String, stackName: String, action: DockerStackAction) =
                DockerActionResult(success = true)
        }
        repeat(4) {
            promServer.enqueue(MockResponse().setResponseCode(403))
            grafanaServer.enqueue(MockResponse().setResponseCode(403))
        }

        val repo = MonitoringRepositoryImpl(
            prometheusClient = PrometheusApiClient(OkHttpClient(), { promServer.url("/").toString().trimEnd('/') }),
            grafanaClient = GrafanaAlertsClient(OkHttpClient(), { grafanaServer.url("/").toString().trimEnd('/') }),
            diunSource = DiunLogAlertSource(countingDockerApi),
        )
        val hosts = listOf(TermixHost(id = 1L, name = "core", status = HostStatus.ONLINE))
        repo.refresh(hosts)
        assertEquals(1, connectCalls)

        repo.clearData()
        refuse = true
        repeat(2) { repo.refresh(hosts) }
        assertEquals("a refused login is not repeated", 2, connectCalls)
        repo.retryLogins()
        repo.refresh(hosts)
        assertEquals("but it is for a press", 3, connectCalls)
    }

    @Test
    fun kumaMonitorWithNoKnownHost_isNotGivenToTheFirstHost() {
        fun infer(hostname: String?, name: String, url: String?) =
            HostKeyMatcher.inferTargetHostFromKuma(monitorHostname = hostname, monitorName = name, monitorUrl = url)

        assertEquals("host unknown", infer(null, "Public website", "https://status.example.com"))
        // Uptime Kuma exports the literal "null" for a monitor without a hostname.
        assertEquals("host unknown", infer("null", "Public website", "https://status.example.com"))
        assertEquals("desktop", infer("192.0.2.20", "Sunshine", null))
        assertEquals("core", infer("null", "docker-host web", "https://status.example.com"))
    }

    @Test
    fun unknownHostLabel_matchesNoHost() {
        HostKeyMatcher.configure("core=host")

        assertNull(HostKeyMatcher.findMatchingHost(listOf(TermixHost(id = 1L, name = "core")), "host unknown"))
    }
}
