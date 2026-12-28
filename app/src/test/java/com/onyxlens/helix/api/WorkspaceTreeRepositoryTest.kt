package com.onyxlens.helix.api

import com.onyxlens.helix.core.api.DockerApi
import com.onyxlens.helix.core.api.SftpApi
import com.onyxlens.helix.core.model.DockerActionResult
import com.onyxlens.helix.core.model.DockerComposeFile
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerLogsResult
import com.onyxlens.helix.core.model.DockerSshSession
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.SftpFileContent
import com.onyxlens.helix.core.model.SftpSession
import com.onyxlens.helix.core.model.SftpTransferResult
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.model.TermixApiException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WorkspaceTreeRepositoryTest {

    private lateinit var fakeDockerApi: FakeDockerApi
    private lateinit var fakeSftpApi: FakeSftpApi
    private lateinit var repository: WorkspaceTreeRepositoryImpl
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        fakeDockerApi = FakeDockerApi()
        fakeSftpApi = FakeSftpApi()
        repository = WorkspaceTreeRepositoryImpl(
            dockerApi = fakeDockerApi,
            sftpApi = fakeSftpApi,
            ioDispatcher = testDispatcher,
        )
    }

    @Test
    fun refreshDockerTree_autoConnectsSession_and_mergesStacksWithContainers() = runTest(testDispatcher) {
        fakeDockerApi.containers = listOf(
            DockerContainer(
                id = "c-auth-1",
                name = "/authentik-server",
                image = "ghcr.io/goauthentik/server:latest",
                state = "running",
                status = "Up 5 hours",
                stackName = "identity",
            ),
            DockerContainer(
                id = "c-auth-2",
                name = "/authentik-worker",
                image = "ghcr.io/goauthentik/server:latest",
                state = "running",
                status = "Up 5 hours",
                stackName = "identity",
            ),
            DockerContainer(
                id = "c-traefik-1",
                name = "/traefik",
                image = "traefik:v3.2",
                state = "exited",
                status = "Exited (0)",
                stackName = "edge",
            ),
        )
        fakeDockerApi.stacks = listOf(
            DockerStack(name = "identity", path = "/srv/stacks/identity")
        )

        val result = repository.refreshDockerTree(hostId = 1L)
        assertTrue(result.isSuccess)

        val session = repository.dockerSessionsByHost.value[1L]
        assertNotNull(session)
        assertEquals("docker-session-1", session?.sessionId)

        val containers = repository.containersByHost.value[1L].orEmpty()
        assertEquals(3, containers.size)

        val stacks = repository.stacksByHost.value[1L].orEmpty()
        assertEquals(2, stacks.size)

        val identityStack = stacks.first { it.name == "identity" }
        assertEquals(2, identityStack.containers.size)
        assertEquals(2, identityStack.runningCount)
        assertEquals("running", identityStack.status)

        // "edge" stack synthesized from container stackName label
        val edgeStack = stacks.first { it.name == "edge" }
        assertEquals(1, edgeStack.containers.size)
        assertEquals(0, edgeStack.runningCount)
        assertEquals("stopped", edgeStack.status)
    }

    private fun container(name: String, running: Boolean = true) =
        DockerContainer(id = "id-$name", name = name, state = if (running) "running" else "exited")

    /** Stack name to the names of its containers, with the loose ones under "". */
    private suspend fun membersOf(stacks: List<DockerStack>, vararg names: String): Map<String, List<String>> {
        fakeDockerApi.stacks = stacks
        fakeDockerApi.containers = names.map { container(it) }
        assertNull(repository.refreshDockerTree(hostId = 1L).exceptionOrNull())
        val flat = repository.containersByHost.value[1L].orEmpty()
            .groupBy({ it.stackName.orEmpty() }, { it.name })
        repository.stacksByHost.value[1L].orEmpty().forEach { stack ->
            assertEquals("both lists agree", flat[stack.name].orEmpty(), stack.containers.map { it.name })
        }
        return flat
    }

    @Test
    fun aContainerWithItsOwnName_isInItsStack_alsoWhenOthersHaveTheStacksName() = runTest(testDispatcher) {
        fakeDockerApi.services = mapOf("monitoring" to listOf("prometheus", "monitoring-grafana-1"))
        val members = membersOf(
            listOf(DockerStack(name = "monitoring", serviceCount = 2)),
            "prometheus", "monitoring-grafana-1", "watcher",
        )
        assertEquals(listOf("prometheus", "monitoring-grafana-1"), members["monitoring"])
        assertEquals(listOf("watcher"), members[""])
        assertEquals(2, repository.stacksByHost.value[1L]!!.single().runningCount)
    }

    @Test
    fun aLooseContainerThatStartsLikeAStack_staysLoose() = runTest(testDispatcher) {
        fakeDockerApi.services = mapOf("media" to listOf("plex", "media-sonarr-1"))
        // As many names start with "media-" as the stack has containers, but not the same ones.
        val members = membersOf(
            listOf(DockerStack(name = "media", serviceCount = 2)),
            "plex", "media-sonarr-1", "media-backup",
        )
        assertEquals(listOf("plex", "media-sonarr-1"), members["media"])
        assertEquals(listOf("media-backup"), members[""])
    }

    @Test
    fun onlyStacksWhoseNamesDoNotAddUp_areAskedFor() = runTest(testDispatcher) {
        fakeDockerApi.services = mapOf("named" to listOf("solo"))
        val members = membersOf(
            listOf(
                DockerStack(name = "app", serviceCount = 1),
                DockerStack(name = "app-db", serviceCount = 2),
                DockerStack(name = "named", serviceCount = 1),
                DockerStack(name = "not-deployed", serviceCount = 0),
            ),
            "app-web-1", "app-db-postgres-1", "app-db_backup_1", "solo",
        )
        assertEquals(listOf("app-web-1"), members["app"])
        assertEquals(listOf("app-db-postgres-1", "app-db_backup_1"), members["app-db"])
        assertEquals(listOf("solo"), members["named"])
        assertEquals(listOf("named"), fakeDockerApi.lookups)
    }

    @Test
    fun aStackTermixCannotReadOrAnswersEmpty_keepsWhatTheNamesSay() = runTest(testDispatcher) {
        fakeDockerApi.services = mapOf("empty" to emptyList())
        val members = membersOf(
            listOf(DockerStack(name = "broken", serviceCount = 3), DockerStack(name = "empty", serviceCount = 3)),
            "broken-web-1", "empty-web-1", "other",
        )
        assertEquals(listOf("broken-web-1"), members["broken"])
        assertEquals(listOf("empty-web-1"), members["empty"])
        assertEquals(listOf("other"), members[""])
    }

    @Test
    fun aConnectionThatDropsDuringALookup_doesNotCostTheList() = runTest(testDispatcher) {
        fakeDockerApi.lookupFailure = java.io.IOException("unexpected end of stream")
        val members = membersOf(listOf(DockerStack(name = "web", serviceCount = 2)), "web-app-1", "own")
        assertEquals(listOf("web-app-1"), members["web"])
        assertEquals(listOf("own"), members[""])
    }

    @Test
    fun aSessionLostWhileAskingForServices_isReconnected() = runTest(testDispatcher) {
        fakeDockerApi.uniqueSessions = true
        fakeDockerApi.lostAtLookup += "docker-session-1-1"
        fakeDockerApi.services = mapOf("named" to listOf("solo"))
        val members = membersOf(listOf(DockerStack(name = "named", serviceCount = 1)), "solo")
        assertEquals(listOf("solo"), members["named"])
        assertEquals(2, fakeDockerApi.connectCount)
    }

    @Test
    fun aSlowReadFromBeforeAStart_doesNotReplaceTheOneAfterIt() = runTest(testDispatcher) {
        fakeDockerApi.containers = listOf(container("plex", running = false))
        val slow = CompletableDeferred<Unit>()
        fakeDockerApi.slowListing = slow
        val before = async { repository.refreshDockerTree(1L) }
        runCurrent()

        fakeDockerApi.containers = listOf(container("plex", running = true))
        repository.performContainerAction(1L, "plex", DockerContainerAction.START).getOrThrow()
        slow.complete(Unit)
        assertTrue(before.await().isSuccess)
        assertTrue(repository.containersByHost.value.getValue(1L).single().isRunning)
    }

    @Test
    fun containerAction_and_fetchLogs_and_stackCompose() = runTest(testDispatcher) {
        val actionResult = repository.performContainerAction(
            hostId = 1L,
            containerId = "c-auth-1",
            action = DockerContainerAction.RESTART,
        )
        assertTrue(actionResult.isSuccess)
        assertEquals("restart", actionResult.getOrThrow().action)
        assertEquals(1, fakeDockerApi.connectCount) // Session reused across refresh

        val logsResult = repository.fetchContainerLogs(
            hostId = 1L,
            containerId = "c-auth-1",
            tail = 50,
        )
        assertTrue(logsResult.isSuccess)
        assertEquals("log line 1\nlog line 2", repository.containerLogs.value["c-auth-1"]?.combinedText)

        val composeRes = repository.updateStackCompose(
            hostId = 1L,
            stackName = "identity",
            content = "services:\n  authentik:\n    image: goauthentik/server:2026.10",
        )
        assertTrue(composeRes.isSuccess)
        assertTrue(composeRes.getOrThrow().content.contains("2026.10"))

        val stackActRes = repository.performStackAction(
            hostId = 1L,
            stackName = "identity",
            action = DockerStackAction.UP,
        )
        assertTrue(stackActRes.isSuccess)
        assertEquals("deploy", stackActRes.getOrThrow().action)
    }

    @Test
    fun sftpBrowseReadAndWrite_managesPerHostSessionAndContent() = runTest(testDispatcher) {
        fakeSftpApi.entriesByPath["/srv"] = listOf(
            SftpEntry(name = "compose.yaml", path = "/srv/compose.yaml", isDirectory = false, sizeBytes = 128),
            SftpEntry(name = "data", path = "/srv/data", isDirectory = true),
        )
        fakeSftpApi.filesByPath["/srv/compose.yaml"] = "services:\n  app:\n    image: alpine"

        val browseRes = repository.browseSftpDirectory(hostId = 2L, path = "/srv")
        assertTrue(browseRes.isSuccess)
        assertEquals("/srv", repository.sftpCurrentPathByHost.value[2L])
        assertEquals(2, repository.sftpEntriesByHost.value[2L]?.size)

        val readRes = repository.readSftpFile(hostId = 2L, path = "/srv/compose.yaml")
        assertTrue(readRes.isSuccess)
        assertEquals("services:\n  app:\n    image: alpine", repository.openFileContent.value?.content)

        val writeRes = repository.writeSftpFile(
            hostId = 2L,
            path = "/srv/compose.yaml",
            content = "services:\n  app:\n    image: alpine:3.20",
        )
        assertTrue(writeRes.isSuccess)
        assertEquals("services:\n  app:\n    image: alpine:3.20", repository.openFileContent.value?.content)
        assertEquals(1, fakeSftpApi.connectCount)

        val transferRes = repository.transferSftpFileToHost(
            sourceHostId = 2L,
            sourcePath = "/srv/compose.yaml",
            targetHostId = 3L,
            targetPath = "/backup/compose.yaml",
        )
        assertTrue(transferRes.isSuccess)
        assertEquals(3L, transferRes.getOrThrow().targetHostId)
    }

    @Test
    fun terminalTabLifecycle_upsertSelectCloseAndClear() {
        val tab1 = TerminalTabState(
            id = "tab-1",
            title = "core",
            target = TerminalTarget.SshHost(hostId = 1, hostName = "core"),
            state = TerminalConnectionState.Connected,
        )
        val tab2 = TerminalTabState(
            id = "tab-2",
            title = "traefik@desktop",
            target = TerminalTarget.DockerConsole(hostId = 2, hostName = "desktop", containerId = "c123", containerName = "traefik"),
            state = TerminalConnectionState.Connecting,
        )

        repository.upsertTerminalTab(tab1)
        assertEquals(1, repository.terminalTabs.value.size)
        assertEquals("tab-1", repository.activeTerminalTabId.value)

        repository.upsertTerminalTab(tab2)
        assertEquals(2, repository.terminalTabs.value.size)
        assertEquals("tab-2", repository.activeTerminalTabId.value)

        repository.selectTerminalTab("tab-1")
        assertEquals("tab-1", repository.activeTerminalTabId.value)

        // Update existing tab-1 without changing count
        repository.upsertTerminalTab(tab1.copy(title = "core [tmux]"))
        assertEquals(2, repository.terminalTabs.value.size)
        assertEquals("core [tmux]", repository.terminalTabs.value.first { it.id == "tab-1" }.title)

        // Closing active tab selects remaining tab
        repository.closeTerminalTab("tab-1")
        assertEquals(1, repository.terminalTabs.value.size)
        assertEquals("tab-2", repository.activeTerminalTabId.value)

        repository.clearWorkspace()
        assertTrue(repository.terminalTabs.value.isEmpty())
        assertNull(repository.activeTerminalTabId.value)
        assertEquals(1, repository.workspaceClears.value)
    }

    @Test
    fun refreshDockerTree_staleSession_dropsCache_reconnectsOnce_andListsContainers() = runTest(testDispatcher) {
        fakeDockerApi.uniqueSessions = true
        fakeDockerApi.containers = listOf(
            DockerContainer(id = "c1", name = "/web", image = "nginx", state = "running", status = "Up"),
        )
        assertTrue(repository.refreshDockerTree(hostId = 1L).isSuccess)
        val firstSession = repository.dockerSessionsByHost.value[1L]!!.sessionId
        // Termix restarted: the cached session id is gone server-side.
        fakeDockerApi.invalidSessionIds += firstSession

        val result = repository.refreshDockerTree(hostId = 1L)

        assertTrue(result.isSuccess)
        assertEquals(2, fakeDockerApi.connectCount)
        assertEquals(1, repository.containersByHost.value[1L].orEmpty().size)
        assertTrue(repository.dockerSessionsByHost.value[1L]!!.sessionId != firstSession)
        assertNull(repository.lastError.value)
    }

    @Test
    fun refreshDockerTree_staleSession_retriesOnlyOnce() = runTest(testDispatcher) {
        fakeDockerApi.uniqueSessions = true
        fakeDockerApi.alwaysStale = true

        val result = repository.refreshDockerTree(hostId = 1L)

        assertTrue(result.isFailure)
        assertEquals(2, fakeDockerApi.connectCount)
        assertEquals(2, fakeDockerApi.listContainersCalls)
        assertNotNull(repository.lastError.value)
    }

    @Test
    fun containerAction_thatDockerRefuses_isAFailureWithItsReason() = runTest(testDispatcher) {
        fakeDockerApi.refusal = "port is already allocated"
        val result = repository.performContainerAction(1L, "c1", DockerContainerAction.START)
        assertEquals("port is already allocated", result.exceptionOrNull()?.message)
    }

    @Test
    fun anActionThatFails_readsTheContainersThatAreThereNow() = runTest(testDispatcher) {
        fakeDockerApi.containers = listOf(DockerContainer(id = "old", name = "plex", state = "exited"))
        repository.refreshDockerTree(1L).getOrThrow()
        // `compose up` elsewhere made it anew, with another id.
        fakeDockerApi.containers = listOf(DockerContainer(id = "new", name = "plex", state = "running"))
        val gone = """{"success":false,"error":"Container not found","code":"CONTAINER_NOT_FOUND"}"""
        fakeDockerApi.actionFailure = termixHttpError(404, gone)

        val start = repository.performContainerAction(1L, "old", DockerContainerAction.START)
        assertEquals("Container not found", start.exceptionOrNull()?.message)
        assertEquals("Container not found", repository.lastError.value?.message)
        assertEquals(listOf("new"), repository.containersByHost.value.getValue(1L).map { it.id })

        fakeDockerApi.containers = emptyList()
        assertTrue(repository.performStackAction(1L, "media", DockerStackAction.UP).isFailure)
        assertTrue("a stack too", repository.containersByHost.value.getValue(1L).isEmpty())
        assertEquals(1, fakeDockerApi.connectCount)
    }

    @Test
    fun anActionWhoseLoginIsRefused_doesNotLogInTwice() = runTest(testDispatcher) {
        fakeDockerApi.connectFailure = termixHttpError(500, """{"success":false,"message":"authentication failed"}""")
        val start = repository.performContainerAction(1L, "c1", DockerContainerAction.START)
        assertEquals("authentication failed", start.exceptionOrNull()?.message)
        assertEquals(1, fakeDockerApi.connectCount)
        assertEquals(0, fakeDockerApi.listContainersCalls)
    }

    @Test
    fun anActionWhoseSessionIsLostTwice_doesNotLogInAThirdTime() = runTest(testDispatcher) {
        val lost = """{"error":"SSH session not found or not connected"}"""
        fakeDockerApi.actionFailure = termixHttpError(400, lost)
        assertTrue(repository.performContainerAction(1L, "c1", DockerContainerAction.START).isFailure)
        assertEquals(2, fakeDockerApi.connectCount)
    }

    @Test
    fun openHost_whenTheNewConnectFails_readsInTheSessionThatIsThere() = runTest(testDispatcher) {
        fakeDockerApi.uniqueSessions = true
        repository.openHost(1L).getOrThrow()
        fakeDockerApi.connectFailure = TermixApiException.NetworkError("Termix did not answer in time")
        fakeDockerApi.containers = listOf(DockerContainer(id = "c1", name = "plex", state = "running"))
        repository.openHost(1L).getOrThrow()
        assertEquals(listOf("c1"), repository.containersByHost.value.getValue(1L).map { it.id })
        assertEquals(2, fakeDockerApi.connectCount)
        assertNull(repository.lastError.value)

        // Now that session is dead too. No third login for this press, and the reason is that of the connect.
        fakeDockerApi.alwaysStale = true
        val dead = repository.openHost(1L)
        assertEquals("Termix did not answer in time", dead.exceptionOrNull()?.message)
        assertEquals("Termix did not answer in time", repository.lastError.value?.message)
        assertEquals("one for each press", 3, fakeDockerApi.connectCount)
        assertEquals("what was read stays", 1, repository.containersByHost.value.getValue(1L).size)

        fakeDockerApi.alwaysStale = false
        fakeDockerApi.connectFailure = null
        repository.openHost(1L).getOrThrow()
        assertEquals(4, fakeDockerApi.connectCount)
    }

    @Test
    fun openHost_withANewSessionThatDoesNotWork_logsInOnce() = runTest(testDispatcher) {
        // Termix answers so when the host asks for a code.
        fakeDockerApi.alwaysStale = true
        assertTrue(repository.openHost(1L).isFailure)
        assertEquals(1, fakeDockerApi.connectCount)
    }

    @Test
    fun aReadAfterAnAction_doesNotLogIn() = runTest(testDispatcher) {
        repository.openHost(1L).getOrThrow()
        // The session ends between the action and the read.
        fakeDockerApi.alwaysStale = true
        repository.performContainerAction(1L, "c1", DockerContainerAction.STOP).getOrThrow()
        assertEquals(1, fakeDockerApi.connectCount)
        assertNotNull("the read says why", repository.lastError.value)
    }

    @Test
    fun aReadThatMayNotLogIn_usesTheSessionAnotherCallMade() = runTest(testDispatcher) {
        fakeDockerApi.uniqueSessions = true
        repository.openHost(1L).getOrThrow()
        val old = repository.dockerSessionsByHost.value.getValue(1L).sessionId
        val gate = CompletableDeferred<Unit>()
        fakeDockerApi.gate = gate
        val read = async { repository.refreshDockerTree(1L, mayLogIn = false) }
        runCurrent()
        fakeDockerApi.gate = null
        repository.connectHostWorkspace(1L).getOrThrow()
        fakeDockerApi.invalidSessionIds += old
        gate.complete(Unit)
        read.await().getOrThrow()
        assertEquals(2, fakeDockerApi.connectCount)
    }

    @Test
    fun openHost_afterASignOut_readsNothing() = runTest(testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        fakeDockerApi.connectGate = gate
        val open = async { repository.openHost(1L) }
        runCurrent()
        repository.clearWorkspace()
        gate.complete(Unit)
        open.join()
        assertTrue(open.isCancelled)
        assertEquals(0, fakeDockerApi.listContainersCalls)
        assertTrue(repository.dockerSessionsByHost.value.isEmpty())
    }

    @Test
    fun anActionThatFailsAfterASignOut_readsNothing() = runTest(testDispatcher) {
        repository.refreshDockerTree(1L).getOrThrow()
        val gate = CompletableDeferred<Unit>()
        fakeDockerApi.gate = gate
        fakeDockerApi.actionFailure = termixHttpError(500, """{"error":"port is taken"}""")
        val start = async { repository.performContainerAction(1L, "c1", DockerContainerAction.START) }
        runCurrent()
        repository.clearWorkspace()
        fakeDockerApi.gate = null
        repository.connectHostWorkspace(1L).getOrThrow()
        gate.complete(Unit)
        start.join()
        assertTrue(start.isCancelled)
        assertEquals("not in the next account's session", 1, fakeDockerApi.listContainersCalls)
    }

    @Test
    fun containerAction_staleSession_reconnectsAndSucceeds() = runTest(testDispatcher) {
        fakeDockerApi.uniqueSessions = true
        assertTrue(repository.refreshDockerTree(hostId = 1L).isSuccess)
        fakeDockerApi.invalidSessionIds += repository.dockerSessionsByHost.value[1L]!!.sessionId

        val result = repository.fetchContainerLogs(hostId = 1L, containerId = "c1", tail = 10)

        assertTrue(result.isSuccess)
        assertEquals(2, fakeDockerApi.connectCount)
    }

    @Test
    fun refreshDockerTree_dockerDisabled_failsWithClearMessage() = runTest(testDispatcher) {
        fakeDockerApi.connectFailure = TermixApiException.HttpError(
            httpStatus = 403,
            responseBody = """{"error":"Docker is disabled","code":"DOCKER_DISABLED"}""",
            message = "HTTP 403 from https://termix.example.com/plugin-api/docker/ssh/connect",
        )

        val result = repository.refreshDockerTree(hostId = 1L)

        assertTrue(result.isFailure)
        assertEquals(
            "Docker is not enabled for this host in Termix Host Settings",
            result.exceptionOrNull()?.message,
        )
        assertEquals(1, fakeDockerApi.connectCount)
    }

    @Test
    fun sftpBrowse_staleSession_reconnectsOnce() = runTest(testDispatcher) {
        fakeSftpApi.uniqueSessions = true
        fakeSftpApi.entriesByPath["/srv"] = listOf(SftpEntry(name = "a", path = "/srv/a"))
        assertTrue(repository.browseSftpDirectory(hostId = 4L, path = "/srv").isSuccess)
        fakeSftpApi.invalidSessionIds += repository.sftpSessionsByHost.value[4L]!!.sessionId

        val result = repository.browseSftpDirectory(hostId = 4L, path = "/srv")

        assertTrue(result.isSuccess)
        assertEquals(2, fakeSftpApi.connectCount)
    }

    /** Loads host 4 once, then ends both of its sessions on the server. */
    private suspend fun loseTheSessions() {
        fakeDockerApi.uniqueSessions = true
        fakeSftpApi.uniqueSessions = true
        fakeSftpApi.entriesByPath["/srv"] = listOf(SftpEntry(name = "a", path = "/srv/a"))
        assertTrue(repository.refreshDockerTree(hostId = 4L).isSuccess)
        assertTrue(repository.browseSftpDirectory(hostId = 4L, path = "/srv").isSuccess)
        fakeDockerApi.invalidSessionIds += repository.dockerSessionsByHost.value[4L]!!.sessionId
        fakeSftpApi.invalidSessionIds += repository.sftpSessionsByHost.value[4L]!!.sessionId
    }

    @Test
    fun callsOnTheSameLostSession_shareOneReconnect() = runTest(testDispatcher) {
        loseTheSessions()
        val gate = CompletableDeferred<Unit>()
        fakeDockerApi.connectGate = gate
        fakeSftpApi.connectGate = gate

        val calls = List(3) { async { repository.browseSftpDirectory(hostId = 4L, path = "/srv") } } +
            List(3) { async { repository.fetchContainerLogs(hostId = 4L, containerId = "c1", tail = 10) } } +
            async { repository.connectHostWorkspace(hostId = 4L) }
        runCurrent()
        assertTrue("all wait for the reconnect", calls.none { it.isCompleted })
        gate.complete(Unit)

        assertTrue(calls.all { it.await().isSuccess })
        assertEquals("files", 2, fakeSftpApi.connectCount)
        assertEquals("docker", 2, fakeDockerApi.connectCount)
    }

    @Test
    fun callsThatWaitForAFailedConnect_failWithIt_andTheNextTriesAgain() = runTest(testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        fakeDockerApi.connectGate = gate
        fakeDockerApi.connectFailure = TermixApiException.NetworkError("The host is off")

        val calls = List(3) { async { repository.refreshDockerTree(hostId = 4L) } }
        runCurrent()
        gate.complete(Unit)
        calls.forEach { assertEquals("The host is off", it.await().exceptionOrNull()?.message) }
        assertEquals(1, fakeDockerApi.connectCount)

        fakeDockerApi.connectFailure = null
        assertTrue(repository.refreshDockerTree(hostId = 4L).isSuccess)
        assertEquals(2, fakeDockerApi.connectCount)
    }

    @Test
    fun whenTheCallThatConnectsIsCancelled_theNextOneConnects() = runTest(testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        fakeDockerApi.connectGate = gate
        val first = async { repository.refreshDockerTree(hostId = 4L) }
        runCurrent()
        val second = async { repository.refreshDockerTree(hostId = 4L) }
        runCurrent()
        first.cancel()
        runCurrent()
        gate.complete(Unit)
        assertTrue(second.await().isSuccess)
        assertEquals(2, fakeDockerApi.connectCount)
    }

    @Test
    fun signingOut_stopsCallsThatWait_andANewSessionDoesNotWaitForThem() = runTest(testDispatcher) {
        val slow = CompletableDeferred<Unit>()
        fakeDockerApi.connectGate = slow
        fakeSftpApi.connectGate = slow
        fakeSftpApi.entriesByPath["/srv"] = listOf(SftpEntry(name = "a", path = "/srv/a"))
        val old = List(2) { async { repository.refreshDockerTree(hostId = 4L) } } +
            List(2) { async { repository.browseSftpDirectory(hostId = 4L, path = "/srv") } } +
            async { repository.performContainerAction(4L, "c1", DockerContainerAction.STOP) } +
            async { repository.writeSftpFile(4L, "/srv/a", "text") }
        runCurrent()
        repository.clearWorkspace()
        fakeDockerApi.connectGate = null
        fakeSftpApi.connectGate = null

        assertTrue(repository.refreshDockerTree(hostId = 4L).isSuccess)
        assertTrue(repository.browseSftpDirectory(hostId = 4L, path = "/srv").isSuccess)
        val session = repository.dockerSessionsByHost.value[4L]
        slow.complete(Unit)
        old.joinAll()

        assertTrue(old.all { it.isCancelled })
        assertEquals("one for each account; the calls that waited open none", 2, fakeDockerApi.connectCount)
        assertEquals(2, fakeSftpApi.connectCount)
        assertEquals(session, repository.dockerSessionsByHost.value[4L])
        assertEquals("nothing runs in the next account's session", 0, fakeDockerApi.actions)
        assertTrue(fakeSftpApi.filesByPath.isEmpty())
    }

    @Test
    fun copyingToAnotherHost_reconnects() = runTest(testDispatcher) {
        loseTheSessions()
        assertTrue(repository.transferSftpFileToHost(4L, "/srv/a", 5L, "/srv/a").isSuccess)
        assertEquals(3, fakeSftpApi.connectCount)
    }

    @Test
    fun signingOutDuringAReconnect_leavesNoSession() = runTest(testDispatcher) {
        fakeSftpApi.uniqueSessions = true
        fakeSftpApi.entriesByPath["/srv"] = listOf(SftpEntry(name = "a", path = "/srv/a"))
        repository.browseSftpDirectory(hostId = 4L, path = "/srv")
        fakeSftpApi.invalidSessionIds += repository.sftpSessionsByHost.value[4L]!!.sessionId
        val gate = CompletableDeferred<Unit>()
        fakeSftpApi.connectGate = gate

        val call = async { repository.browseSftpDirectory(hostId = 4L, path = "/srv") }
        runCurrent()
        assertEquals("waiting for the reconnect", 2, fakeSftpApi.connectCount)
        repository.clearWorkspace()
        gate.complete(Unit)
        call.join()

        assertTrue(call.isCancelled)
        assertTrue(repository.sftpSessionsByHost.value.isEmpty())
        assertNull(repository.lastError.value)
    }

    @Test
    fun requestsStillRunningWhenTheWorkspaceIsClearedChangeNothing() = runTest(testDispatcher) {
        fakeSftpApi.entriesByPath["/srv"] = listOf(SftpEntry(name = "a", path = "/srv/a"))
        repository.connectHostWorkspace(1L)
        repository.browseSftpDirectory(1L, "/srv")
        val gate = CompletableDeferred<Unit>()
        fakeDockerApi.gate = gate
        fakeSftpApi.gate = gate

        val requests = listOf(
            async { repository.connectHostWorkspace(2L) },
            async { repository.refreshDockerTree(1L) },
            async { repository.fetchContainerLogs(1L, "c1", 10) },
            async { repository.performContainerAction(1L, "c1", DockerContainerAction.RESTART) },
            async { repository.browseSftpDirectory(1L, "/srv") },
            async { repository.readSftpFile(1L, "/srv/a") },
            async { repository.writeSftpFile(1L, "/srv/a", "text") },
        )
        runCurrent()
        repository.clearWorkspace()
        gate.complete(Unit)
        requests.joinAll()

        assertTrue("replies reach no caller", requests.all { it.isCancelled })
        assertEquals("no reload after the action", 0, fakeDockerApi.listContainersCalls - 1)
        assertTrue(repository.dockerSessionsByHost.value.isEmpty())
        assertTrue(repository.containersByHost.value.isEmpty())
        assertTrue(repository.stacksByHost.value.isEmpty())
        assertTrue(repository.containerLogs.value.isEmpty())
        assertTrue(repository.sftpSessionsByHost.value.isEmpty())
        assertTrue(repository.sftpCurrentPathByHost.value.isEmpty())
        assertTrue(repository.sftpEntriesByHost.value.isEmpty())
        assertNull(repository.openFileContent.value)
        assertNull(repository.lastError.value)
    }

    internal class FakeDockerApi : DockerApi {
        var connectCount = 0
        var listContainersCalls = 0
        /** The next listing waits for it, and then gives the containers from before the wait. */
        var slowListing: CompletableDeferred<Unit>? = null
        /** While set, connects, listings, logs and container actions wait for it. */
        var gate: CompletableDeferred<Unit>? = null
        /** While set, connects wait for it. */
        var connectGate: CompletableDeferred<Unit>? = null
        var uniqueSessions = false
        var alwaysStale = false
        val invalidSessionIds = mutableSetOf<String>()
        var connectFailure: Throwable? = null
        var containers: List<DockerContainer> = emptyList()
        var stacks: List<DockerStack> = emptyList()
        private val composeByStack = mutableMapOf<String, String>()

        override suspend fun connectSsh(hostId: Long): DockerSshSession {
            val attempt = ++connectCount
            gate?.await()
            connectGate?.await()
            connectFailure?.let { throw it }
            return DockerSshSession(
                sessionId = if (uniqueSessions) "docker-session-$hostId-$attempt" else "docker-session-$hostId",
                hostId = hostId,
                connected = true,
            )
        }

        override suspend fun keepaliveSsh(sessionId: String): Boolean = true

        private fun checkSession(sessionId: String) {
            if (alwaysStale || sessionId in invalidSessionIds) {
                throw TermixApiException.HttpError(
                    httpStatus = 400,
                    responseBody = """{"error":"SSH session not found or not connected"}""",
                    message = "HTTP 400 from https://termix.example.com/x: SSH session not found or not connected",
                )
            }
        }

        override suspend fun listContainers(sessionId: String, all: Boolean): List<DockerContainer> {
            listContainersCalls++
            val seen = containers
            slowListing?.let {
                slowListing = null
                it.await()
                return seen
            }
            gate?.await()
            checkSession(sessionId)
            listFailure?.let { throw it }
            return containers
        }

        /** When set, Docker says no with this reason, in a reply that itself succeeds. */
        var refusal: String? = null
        var listFailure: Throwable? = null
        var actions = 0
        /** While set, actions on containers and stacks fail with it. */
        var actionFailure: Throwable? = null

        override suspend fun containerAction(
            sessionId: String,
            containerId: String,
            action: DockerContainerAction,
        ): DockerActionResult {
            gate?.await()
            actions++
            actionFailure?.let { throw it }
            return DockerActionResult(
                success = refusal == null,
                action = action.wireName,
                targetId = containerId,
                message = refusal,
            )
        }

        override suspend fun getContainerLogs(
            sessionId: String,
            containerId: String,
            tail: Int,
        ): DockerLogsResult {
            gate?.await()
            checkSession(sessionId)
            return DockerLogsResult(
                containerId = containerId,
                logs = "log line 1\nlog line 2",
                tail = tail,
            )
        }

        override suspend fun listStacks(sessionId: String): List<DockerStack> = stacks

        /** The containers Termix names for a stack. A stack that is not here cannot be read. */
        var services: Map<String, List<String>> = emptyMap()
        val lookups = mutableListOf<String>()
        var lookupFailure: Throwable? = null
        /** Sessions that end after the container list was read. */
        val lostAtLookup = mutableSetOf<String>()

        override suspend fun listStackContainerNames(sessionId: String, stackName: String): List<String> {
            lookups += stackName
            val lost = TermixApiException.HttpError(
                httpStatus = 400,
                responseBody = """{"error":"SSH session not found or not connected"}""",
            )
            (lookupFailure ?: lost.takeIf { sessionId in lostAtLookup })?.let { throw it }
            return services[stackName] ?: throw TermixApiException.HttpError(httpStatus = 500)
        }

        override suspend fun getStackCompose(sessionId: String, stackName: String): DockerComposeFile =
            DockerComposeFile(
                stackName = stackName,
                content = composeByStack[stackName] ?: "services: {}",
            )

        override suspend fun updateStackCompose(
            sessionId: String,
            stackName: String,
            content: String,
        ): DockerComposeFile {
            composeByStack[stackName] = content
            return DockerComposeFile(stackName = stackName, content = content)
        }

        override suspend fun stackAction(
            sessionId: String,
            stackName: String,
            action: DockerStackAction,
        ): DockerActionResult {
            actionFailure?.let { throw it }
            return DockerActionResult(success = true, action = action.wireName, targetId = stackName)
        }
    }

    @Test
    fun sftpBrowse_marksSymlinkToDirectoryAsNavigable_andKeepsFileSymlinkAsFile() = runTest(testDispatcher) {
        fakeSftpApi.entriesByPath["/srv"] = listOf(
            SftpEntry(name = "link-dir", path = "/srv/link-dir", isSymlink = true, linkTarget = "data"),
            SftpEntry(name = "link-file", path = "/srv/link-file", isSymlink = true, linkTarget = "compose.yaml"),
            SftpEntry(name = "data", path = "/srv/data", isDirectory = true),
        )
        fakeSftpApi.entriesByPath["/srv/data"] = emptyList()

        val browseRes = repository.browseSftpDirectory(hostId = 4L, path = "/srv")
        assertTrue(browseRes.isSuccess)
        val entries = browseRes.getOrThrow()
        assertTrue(entries[0].isDirectory)
        assertTrue(entries[0].isSymlink)
        assertFalse(entries[1].isDirectory)
        assertTrue(entries[1].isSymlink)
        assertTrue(entries[2].isDirectory)
    }

    internal class FakeSftpApi : SftpApi {
        var connectCount = 0
        var connectFailure: Throwable? = null
        var transferCalls = 0
        var uniqueSessions = false
        /** While set, listings, reads and writes wait for it. */
        var gate: CompletableDeferred<Unit>? = null
        /** While set, connects wait for it. */
        var connectGate: CompletableDeferred<Unit>? = null
        val invalidSessionIds = mutableSetOf<String>()
        val entriesByPath = mutableMapOf<String, List<SftpEntry>>()
        val filesByPath = mutableMapOf<String, String>()

        override suspend fun connect(hostId: Long): SftpSession {
            val attempt = ++connectCount
            connectGate?.await()
            connectFailure?.let { throw it }
            return SftpSession(
                sessionId = if (uniqueSessions) "sftp-session-$hostId-$attempt" else "sftp-session-$hostId",
                hostId = hostId,
                homePath = "/home/user",
                connected = true,
            )
        }

        private fun checkSession(sessionId: String) {
            if (sessionId in invalidSessionIds) {
                throw TermixApiException.HttpError(
                    httpStatus = 400,
                    responseBody = """{"error":"SSH connection not established"}""",
                    message = "HTTP 400 from https://termix.example.com/x: SSH connection not established",
                )
            }
        }

        override suspend fun listFiles(sessionId: String, path: String): List<SftpEntry> {
            gate?.await()
            checkSession(sessionId)
            return entriesByPath[path] ?: throw IllegalStateException("not a directory: $path")
        }

        override suspend fun readFile(sessionId: String, path: String): SftpFileContent {
            gate?.await()
            return SftpFileContent(path = path, content = filesByPath[path].orEmpty())
        }

        override suspend fun writeFile(
            sessionId: String,
            path: String,
            content: String,
        ): SftpTransferResult {
            gate?.await()
            filesByPath[path] = content
            return SftpTransferResult(
                success = true,
                targetPath = path,
                bytesTransferred = content.length.toLong(),
            )
        }

        override suspend fun downloadFile(sessionId: String, path: String): ByteArray =
            filesByPath[path].orEmpty().encodeToByteArray()

        override suspend fun uploadFile(
            sessionId: String,
            path: String,
            bytes: ByteArray,
        ): SftpTransferResult {
            filesByPath[path] = bytes.decodeToString()
            return SftpTransferResult(
                success = true,
                targetPath = path,
                bytesTransferred = bytes.size.toLong(),
            )
        }

        override suspend fun transferToHost(
            sourceSessionId: String,
            sourcePath: String,
            destSessionId: String,
            targetPath: String,
        ): SftpTransferResult {
            transferCalls++
            checkSession(sourceSessionId)
            checkSession(destSessionId)
            return SftpTransferResult(
                success = true,
                sourcePath = sourcePath,
                targetPath = targetPath,
                bytesTransferred = 64L,
            )
        }
    }
}
