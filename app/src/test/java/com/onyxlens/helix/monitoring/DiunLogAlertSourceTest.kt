package com.onyxlens.helix.monitoring

import com.onyxlens.helix.TestSite
import com.onyxlens.helix.api.termixHttpError
import com.onyxlens.helix.core.api.DockerApi
import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.DockerActionResult
import com.onyxlens.helix.core.model.DockerComposeFile
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerLogsResult
import com.onyxlens.helix.core.model.DockerSshSession
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.MonitoringSourceException
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.state.MonitoringViewModel
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DiunLogAlertSourceTest {
    init {
        TestSite.apply()
    }


    private class FakeDockerApi(
        private val containers: List<DockerContainer>,
        private val logs: String,
    ) : DockerApi {
        var connectCalls = 0
        var lastTail = 0
        var connectGate: CompletableDeferred<Unit>? = null

        override suspend fun connectSsh(hostId: Long): DockerSshSession {
            connectCalls++
            connectGate?.await()
            loginFailure?.let { throw it }
            return DockerSshSession(sessionId = newSession ?: "sess-$hostId", hostId = hostId)
        }

        override suspend fun keepaliveSsh(sessionId: String): Boolean = true
        var newSession: String? = null
        var loginFailure: Exception? = null
        var listFailure: Exception? = null
        val lostSessions = mutableSetOf<String>()
        override suspend fun listContainers(sessionId: String, all: Boolean): List<DockerContainer> {
            if (sessionId in lostSessions) {
                throw termixHttpError(400, """{"error":"SSH session not found or not connected"}""")
            }
            listFailure?.let { throw it }
            return containers
        }
        override suspend fun containerAction(sessionId: String, containerId: String, action: DockerContainerAction) =
            DockerActionResult(success = true)

        override suspend fun getContainerLogs(sessionId: String, containerId: String, tail: Int): DockerLogsResult {
            lastTail = tail
            return DockerLogsResult(containerId = containerId, logs = logs, tail = tail)
        }

        override suspend fun listStacks(sessionId: String): List<DockerStack> = emptyList()
        override suspend fun getStackCompose(sessionId: String, stackName: String) = DockerComposeFile()
        override suspend fun updateStackCompose(sessionId: String, stackName: String, content: String) = DockerComposeFile()
        override suspend fun stackAction(sessionId: String, stackName: String, action: DockerStackAction) =
            DockerActionResult(success = true)
    }

    @Test
    fun fetchDiunAlerts_parsesAndDeduplicatesRealDiunLogLines(): Unit = runBlocking {
        val sampleLogs = """
            Mon, 23 Nov 2026 17:00:00 EST INF Starting Diun version=4.28.0
            Mon, 23 Nov 2026 18:00:34 EST INF New image found image=ghcr.io/paperless-ngx/paperless-ngx:3.5 provider=docker
            Mon, 23 Nov 2026 18:00:35 EST INF Image update found image=lscr.io/linuxserver/plex:1.41.2
            Mon, 23 Nov 2026 18:30:00 EST INF New image found image=ghcr.io/paperless-ngx/paperless-ngx:3.5 provider=docker
            Mon, 23 Nov 2026 18:30:01 EST INF Jobs completed
        """.trimIndent()

        val dockerApi = FakeDockerApi(
            containers = listOf(
                DockerContainer(id = "c-1", name = "/traefik", state = "running"),
                DockerContainer(id = "c-diun", name = "/diun", state = "running"),
            ),
            logs = sampleLogs,
        )
        val source = DiunLogAlertSource(dockerApi)
        val hosts = listOf(
            TermixHost(id = 7L, name = "core", ip = "192.0.2.10"),
            TermixHost(id = 8L, name = "desktop", ip = "192.0.2.20"),
        )

        val alerts = source.fetchDiunAlerts(hosts)
        assertEquals(1, dockerApi.connectCalls)
        assertEquals(200, dockerApi.lastTail)
        assertEquals(2, alerts.size)

        val paperless = alerts[0]
        assertEquals(AlertSource.DIUN, paperless.source)
        assertEquals(AlertSeverity.INFO, paperless.severity)
        assertEquals("Update: paperless-ngx:3.5", paperless.title)
        assertEquals("ghcr.io/paperless-ngx/paperless-ngx:3.5", paperless.summary)
        assertEquals("host unknown", paperless.targetHostName)
        assertNull(paperless.targetHostId)
        assertNotNull(paperless.triggeredAtEpochMs)

        val plex = alerts[1]
        assertEquals("Update: plex:1.41.2", plex.title)
        assertEquals("lscr.io/linuxserver/plex:1.41.2", plex.summary)
    }

    @Test
    fun diunUpdates_doNotPointAtTheHostThatRunsDiun(): Unit = runBlocking {
        val dockerApi = FakeDockerApi(
            containers = listOf(DockerContainer(id = "c-diun", name = "diun", state = "running")),
            logs = "Mon, 23 Nov 2026 18:00:34 EST INF New image found image=lscr.io/linuxserver/plex:1.41.2",
        )
        val hosts = listOf(TermixHost(id = 7L, name = "core"), TermixHost(id = 8L, name = "desktop"))

        // Diun runs on core, but its log line does not say which host uses the image.
        val alert = DiunLogAlertSource(dockerApi).fetchDiunAlerts(hosts).single()

        assertEquals("host unknown", alert.targetHostName)
        assertNull(alert.targetHostId)
        assertNull(MonitoringViewModel.resolveAlertTargetHost(alert, hosts))
    }

    @Test
    fun fetchDiunAlerts_reusesExistingSessionWhenProvided(): Unit = runBlocking {
        val dockerApi = FakeDockerApi(
            containers = listOf(DockerContainer(id = "c-diun", name = "diun", state = "running")),
            logs = "Mon, 23 Nov 2026 18:00:34 EST INF New image found image=ghcr.io/immich-app/immich-server:v1.120.0",
        )
        val source = DiunLogAlertSource(
            dockerApi = dockerApi,
            existingSessionIdProvider = { hostId -> if (hostId == 7L) "existing-sess" else null },
        )
        val alerts = source.fetchDiunAlerts(listOf(TermixHost(id = 7L, name = "core")))
        assertEquals(0, dockerApi.connectCalls)
        assertEquals(1, alerts.size)
        assertEquals("Update: immich-server:v1.120.0", alerts.first().title)
    }

    @Test
    fun fetchDiunAlerts_cachesFallbackSessionAcrossRefreshesAndParsesMuxHeaders(): Unit = runBlocking {
        val muxLine = "\u0001\u0000\u0000\u0000\u0000\u0000\u0000\u005F2026-11-23T23:00:34Z Mon, 23 Nov 2026 18:00:34 EST INF New image found image=ghcr.io/authelia/authelia:4.38"
        val dockerApi = FakeDockerApi(
            containers = listOf(DockerContainer(id = "c-diun", name = "/diun", state = "running")),
            logs = muxLine,
        )
        val source = DiunLogAlertSource(dockerApi)
        val hosts = listOf(TermixHost(id = 7L, name = "core"))

        // First refresh connects once; second refresh reuses cached fallback session without leaking
        val first = source.fetchDiunAlerts(hosts)
        val second = source.fetchDiunAlerts(hosts)
        assertEquals(1, dockerApi.connectCalls)
        assertEquals(1, first.size)
        assertEquals("Update: authelia:4.38", first.first().title)
        assertNotNull(first.first().triggeredAtEpochMs)
        assertEquals(1, second.size)

        // clearSessions forces fresh SSH session on next refresh
        source.clearSessions()
        source.fetchDiunAlerts(hosts)
        assertEquals(2, dockerApi.connectCalls)
    }

    private val core = listOf(TermixHost(id = 7L, name = "core"))
    /** Plugin-Docker 1.5.0, the end of `startConnect`. */
    private fun hostSays(message: String) =
        termixHttpError(500, """{"success":false,"message":"$message","connectionLogs":[]}""")

    private val refused =
        termixHttpError(500, """{"success":false,"message":"authentication failed","connectionLogs":[]}""")
    private fun apiWithDiun() = FakeDockerApi(listOf(DockerContainer(id = "c-diun", name = "diun")), logs = "")

    /** What each of [times] checks says went wrong; null for a check that worked. */
    private suspend fun DiunLogAlertSource.check(times: Int = 1): List<String?> =
        List(times) { runCatching { fetchDiunAlerts(core) }.exceptionOrNull()?.message }

    @Test
    fun aLoginThatIsRefused_isNotRepeatedByItself(): Unit = runBlocking {
        val api = apiWithDiun().apply { loginFailure = refused }
        val source = DiunLogAlertSource(api)
        assertEquals(List(3) { "Diun SSH connect failed on core: authentication failed" }, source.check(times = 3))
        assertEquals(1, api.connectCalls)

        source.retryLogins()
        source.check(times = 2)
        assertEquals("a press tries it once more", 2, api.connectCalls)

        source.clearSessions()
        api.loginFailure = null
        assertEquals("another account may be let in", listOf(null, null), source.check(times = 2))
        assertEquals(3, api.connectCalls)
    }

    @Test
    fun afterARefusedLogin_theSessionOfWorkspaceIsUsed(): Unit = runBlocking {
        val api = apiWithDiun().apply { loginFailure = refused }
        var workspaceSession: String? = null
        val source = DiunLogAlertSource(api, { workspaceSession })
        source.check()
        workspaceSession = "of-workspace"
        assertEquals(listOf(null), source.check())
        assertEquals(1, api.connectCalls)
    }

    @Test
    fun onlyAFailureThatCannotBeALogin_isTriedAgainByItself(): Unit = runBlocking {
        suspend fun loginsInTwoChecks(failure: Exception): Int {
            val api = apiWithDiun().apply { loginFailure = failure }
            DiunLogAlertSource(api).check(times = 2)
            return api.connectCalls
        }
        listOf(
            TermixApiException.NetworkError("Termix did not answer in time", neverSent = true),
            TermixApiException.DataExpired(),
            TermixApiException.Unauthorized(responseBody = """{"error":"Authentication required"}"""),
            termixHttpError(503, "<html>no server</html>"),
            termixHttpError(526, "<html>certificate</html>"),
            termixHttpError(530, "<html>tunnel</html>"),
            // The host restarts.
            hostSays("connect ECONNREFUSED 192.0.2.10:22"),
            hostSays("connect EHOSTUNREACH 192.0.2.10:22"),
            hostSays("getaddrinfo ENOTFOUND server.example.com"),
            termixHttpError(403, """{"error":"Docker is not enabled for this host.","connectionLogs":[]}"""),
        ).forEach { assertEquals("$it", 2, loginsInTwoChecks(it)) }

        val logs = """"connectionLogs":[]"""
        listOf(
            TermixApiException.NetworkError("Termix did not answer in time"),
            TermixApiException.Unauthorized(responseBody = """{"error":"Sign in first",$logs}"""),
            TermixApiException.ParseError("odd"),
            termixHttpError(504, "<html>too slow</html>"),
            termixHttpError(503, """{"error":"odd",$logs}"""),
            termixHttpError(500, "{}"),
            hostSays("Timed out while waiting for handshake"),
            hostSays("read ETIMEDOUT"),
        ).forEach { assertEquals("$it", 1, loginsInTwoChecks(it)) }
    }

    @Test
    fun aSessionThatIsLost_isReplacedOnce_alsoWhenWorkspaceStillNamesIt(): Unit = runBlocking {
        val api = apiWithDiun().apply { lostSessions += "of-workspace" }
        val source = DiunLogAlertSource(api, { "of-workspace" })
        assertEquals(List(3) { null }, source.check(times = 3))
        assertEquals(1, api.connectCalls)
    }

    @Test
    fun itsOwnSessionThatIsLost_isReplacedOnce(): Unit = runBlocking {
        val api = apiWithDiun()
        val source = DiunLogAlertSource(api)
        source.check()
        api.lostSessions += "sess-7"
        api.newSession = "after-the-restart"
        assertEquals("Termix restarted", List(3) { null }, source.check(times = 3))
        assertEquals(2, api.connectCalls)
    }

    @Test
    fun aSessionThatDoesNotWorkFromTheStart_isAFailedLogin(): Unit = runBlocking {
        val api = apiWithDiun().apply { lostSessions += "sess-7" }
        val messages = DiunLogAlertSource(api).check(times = 3)
        assertEquals(List(3) { "Diun SSH connect failed on core: The session does not work" }, messages)
        assertEquals(1, api.connectCalls)
    }

    @Test
    fun whenDockerFails_itDoesNotLogInAgain(): Unit = runBlocking {
        val api = apiWithDiun().apply { listFailure = termixHttpError(500, """{"error":"No Docker here"}""") }
        val messages = DiunLogAlertSource(api, { "of-workspace" }).check(times = 2)
        assertEquals(List(2) { "Diun container list failed: No Docker here" }, messages)
        assertEquals(0, api.connectCalls)
    }

    @Test
    fun checksAtTheSameTime_shareOneLogin(): Unit = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val api = apiWithDiun().apply {
            loginFailure = refused
            connectGate = gate
        }
        val source = DiunLogAlertSource(api)
        val checks = List(3) { launch(start = CoroutineStart.UNDISPATCHED) { source.check() } }
        gate.complete(Unit)
        checks.joinAll()
        assertEquals(1, api.connectCalls)
    }

    @Test
    fun aLoginRefusedAfterASignOut_doesNotHoldTheNextAccountBack(): Unit = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val api = apiWithDiun().apply {
            loginFailure = refused
            connectGate = gate
        }
        val source = DiunLogAlertSource(api)
        val old = launch(start = CoroutineStart.UNDISPATCHED) { source.check() }
        source.clearSessions()
        gate.complete(Unit)
        old.join()
        api.loginFailure = null
        assertEquals(listOf(null), source.check())
        assertEquals(2, api.connectCalls)
    }

    @Test
    fun withoutAHostOrARunningDiun_itSaysSo(): Unit = runBlocking {
        val core = listOf(TermixHost(id = 7L, name = "core"))
        suspend fun failure(diunHost: String, hosts: List<TermixHost>): MonitoringSourceException {
            val api = FakeDockerApi(containers = listOf(DockerContainer(id = "c1", name = "plex")), logs = "")
            return runCatching { DiunLogAlertSource(api, diunHostName = diunHost).fetchDiunAlerts(hosts) }
                .exceptionOrNull() as MonitoringSourceException
        }
        assertTrue("turned off", failure(diunHost = "", hosts = core).notSetUp)
        assertEquals("Diun is not running on core", failure(diunHost = "core", hosts = core).message)
        val nas = listOf(TermixHost(id = 8L, name = "nas"))
        assertEquals("Termix has no host named core", failure(diunHost = "core", hosts = nas).message)
        assertEquals("The list of hosts is not there", failure(diunHost = "core", hosts = emptyList()).message)
    }

    @Test
    fun diunIsFound_byItsName_itsComposeName_orItsImage(): Unit = runBlocking {
        suspend fun find(vararg containers: DockerContainer) = runCatching {
            DiunLogAlertSource(FakeDockerApi(containers = containers.toList(), logs = ""), diunHostName = "core")
                .fetchDiunAlerts(listOf(TermixHost(id = 7L, name = "core")))
        }.isSuccess
        listOf("diun", "/diun", "monitoring-diun-1", "monitoring_diun_1", "diun-1").forEach {
            assertTrue(it, find(DockerContainer(id = "c", name = it)))
        }
        listOf("crazymax/diun", "ghcr.io/crazy-max/diun:4.29", "registry:5000/diun@sha256:ab").forEach {
            assertTrue(it, find(DockerContainer(id = "c", name = "updates", image = it)))
        }
        listOf("diun-exporter", "mydiun", "diunette-1").forEach {
            assertEquals(it, false, find(DockerContainer(id = "c", name = it, image = "example/$it:1")))
        }
    }

    @Test
    fun aSessionOpenedBeforeClearSessionsIsNotKept(): Unit = runBlocking {
        val dockerApi = FakeDockerApi(containers = listOf(DockerContainer(id = "c-diun", name = "diun")), logs = "")
        val source = DiunLogAlertSource(dockerApi)
        val hosts = listOf(TermixHost(id = 7L, name = "core"))
        val gate = CompletableDeferred<Unit>()
        dockerApi.connectGate = gate

        val fetch = launch(start = CoroutineStart.UNDISPATCHED) { source.fetchDiunAlerts(hosts) }
        source.clearSessions()
        gate.complete(Unit)
        fetch.join()
        source.fetchDiunAlerts(hosts)

        assertEquals(2, dockerApi.connectCalls)
    }

    @Test
    fun fetchDiunAlerts_cancellationDuringListContainersDoesNotReconnect(): Unit = runBlocking {
        var connectCount = 0
        val cancellingApi = object : DockerApi {
            override suspend fun connectSsh(hostId: Long): DockerSshSession {
                connectCount++
                return DockerSshSession(sessionId = "s-$hostId", hostId = hostId)
            }
            override suspend fun keepaliveSsh(sessionId: String) = true
            override suspend fun listContainers(sessionId: String, all: Boolean): List<DockerContainer> {
                throw CancellationException("Parent scope cancelled")
            }
            override suspend fun containerAction(sessionId: String, containerId: String, action: DockerContainerAction) =
                DockerActionResult(success = true)
            override suspend fun getContainerLogs(sessionId: String, containerId: String, tail: Int) =
                DockerLogsResult()
            override suspend fun listStacks(sessionId: String) = emptyList<DockerStack>()
            override suspend fun getStackCompose(sessionId: String, stackName: String) = DockerComposeFile()
            override suspend fun updateStackCompose(sessionId: String, stackName: String, content: String) = DockerComposeFile()
            override suspend fun stackAction(sessionId: String, stackName: String, action: DockerStackAction) =
                DockerActionResult(success = true)
        }
        val source = DiunLogAlertSource(
            dockerApi = cancellingApi,
            existingSessionIdProvider = { "existing-session" },
        )
        try {
            source.fetchDiunAlerts(listOf(TermixHost(id = 7L, name = "core")))
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            assertEquals(0, connectCount)
        }
    }
}
