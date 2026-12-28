package com.onyxlens.helix.testmode

import com.onyxlens.helix.api.DockerApiClient
import com.onyxlens.helix.api.HomelabRepositoryImpl
import com.onyxlens.helix.api.SftpApiClient
import com.onyxlens.helix.api.TermixApiClient
import com.onyxlens.helix.api.WorkspaceTreeRepositoryImpl
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.TermixApiException
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The unfriendly replies, read through the API clients the app uses. */
class FakeTermixServerTest {

    /** How long the server would have waited, so that no test waits. */
    private val waits = mutableListOf<Long>()
    private val http = FakeTermixServer.client(FakeTermixServer(pause = { waits += it }))
    private val docker = DockerApiClient(http, FakeTermixServer.BASE_URL)
    private val files = SftpApiClient(http, FakeTermixServer.BASE_URL)
    private val termix = FakeTermixApi(TermixApiClient(http, FakeTermixServer.BASE_URL))

    private suspend fun httpError(call: suspend () -> Any?): TermixApiException.HttpError =
        runCatching { call() }.exceptionOrNull() as TermixApiException.HttpError

    @Test
    fun aStackTermixDoesNotManage_isListedWithoutAFile() = runTest {
        val session = docker.connectSsh(1).sessionId
        assertTrue("legacy" in docker.listStacks(session).map { it.name })
        assertEquals("", docker.getStackCompose(session, "legacy").content)
        assertEquals(404, httpError { docker.updateStackCompose(session, "legacy", "services: {}") }.httpStatus)
        assertTrue(docker.getStackCompose(session, "media").content.startsWith("services:"))
    }

    @Test
    fun aContainerWithItsOwnName_isOnlyTiedToItsStackByTheServiceList() = runTest {
        val session = docker.connectSsh(1).sessionId
        val names = docker.listContainers(session, all = true).map { it.name }
        assertTrue(names.containsAll(listOf("prometheus", "watcher", "backup")))
        assertTrue("the list does not name the stack", docker.listContainers(session, true).all { it.stackName == null })
        assertEquals(
            listOf("prometheus", "monitoring-grafana-1"),
            docker.listStackContainerNames(session, "monitoring"),
        )
    }

    @Test
    fun theWorkspace_putsEveryContainerInItsStack() = runTest {
        val workspace = WorkspaceTreeRepositoryImpl(docker, files, Dispatchers.Unconfined)
        assertNull(workspace.refreshDockerTree(1).exceptionOrNull())
        val stacks = workspace.stacksByHost.value[1].orEmpty().associateBy { it.name }
        assertEquals(setOf("legacy", "media", "monitoring"), stacks.keys)
        val monitoring = stacks.getValue("monitoring")
        assertEquals(listOf("prometheus", "monitoring-grafana-1"), monitoring.containers.map { it.name })
        assertEquals(1, monitoring.runningCount)
        val loose = workspace.containersByHost.value[1].orEmpty().filter { it.stackName == null }
        assertEquals(listOf("watcher", "backup"), loose.map { it.name })
    }

    @Test
    fun aPortInUse_failsTheContainerAndItsStack() = runTest {
        val session = docker.connectSsh(1).sessionId
        val start = httpError { docker.containerAction(session, "c1mon0002", DockerContainerAction.START) }
        val deploy = httpError { docker.stackAction(session, "monitoring", DockerStackAction.UP) }
        listOf(start, deploy).forEach {
            assertEquals(500, it.httpStatus)
            assertTrue(it.responseBody.orEmpty().contains("port is already allocated"))
        }
        assertTrue(docker.containerAction(session, "c1mon0001", DockerContainerAction.RESTART).success)
    }

    @Test
    fun everyFailure_readsAsASentence() = runTest {
        val session = docker.connectSsh(1).sessionId
        val folder = files.connect(1).sessionId
        val workspace = WorkspaceTreeRepositoryImpl(docker, files, Dispatchers.Unconfined)
        val messages = listOf(
            httpError { docker.containerAction(session, "c1mon0002", DockerContainerAction.START) },
            httpError { docker.stackAction(session, "monitoring", DockerStackAction.UP) },
            httpError { docker.connectSsh(4) },
            httpError { files.connect(3) },
            httpError { files.listFiles(folder, "/lost+found") },
            httpError { files.readFile(folder, "/opt/app/disk.img") },
            httpError { files.readFile(folder, "/etc/gone") },
            httpError { workspace.refreshDockerTree(5).getOrThrow() },
        ).map { it.message }
        messages.forEach { assertFalse(it, "http" in it.lowercase() || "{" in it || "example.com" in it) }
        assertEquals("File not found", messages[6])
        assertEquals("Docker is not enabled for this host in Termix Host Settings", messages[7])
    }

    @Test
    fun aSlowPullAndStop_timeOutOnlyForAClientThatDoesNotWait() = runTest {
        val session = docker.connectSsh(1).sessionId
        val slow = mapOf(
            "stacks/$session/media/action" to SLOW_PULL_MS,
            "containers/$session/c1media01/stop" to SLOW_STOP_MS,
        )
        slow.forEach { (path, needed) ->
            val body = """{"action":"pull"}""".toRequestBody("application/json".toMediaType())
            val call = Request.Builder().url("${FakeTermixServer.BASE_URL}/plugin-api/docker/$path").post(body).build()

            waits.clear()
            assertThrows(IOException::class.java) { http.newCall(call).execute() }
            assertEquals(listOf(http.readTimeoutMillis.toLong()), waits)

            waits.clear()
            val patient = http.newBuilder().readTimeout(1, TimeUnit.MINUTES).build()
            patient.newCall(call).execute().use { assertEquals(200, it.code) }
            assertEquals(listOf(needed), waits)
        }
    }

    @Test
    fun ordinaryDockerCalls_work() = runTest {
        val session = docker.connectSsh(1).sessionId
        assertTrue(docker.keepaliveSsh(session))
        assertTrue(docker.getContainerLogs(session, "c1mon0001", tail = 200).logs.contains("prometheus started"))
        docker.updateStackCompose(session, "media", "services: {}")
        assertEquals(400, httpError { docker.updateStackCompose(session, "media", " ") }.httpStatus)
        val running = docker.listContainers(session, all = false)
        assertEquals(5, running.size)
        assertTrue(running.all { it.state == "running" })
    }

    @Test
    fun ordinaryFileCalls_work() = runTest {
        val session = files.connect(1).sessionId
        val destination = files.connect(2).sessionId
        assertTrue(files.writeFile(session, "/etc/motd", "Hello").success)
        assertTrue(files.transferToHost(session, "/etc/motd", destination, "/etc/motd").success)
    }

    @Test
    fun aFolderOrFileThatIsGone_isNotFound() = runTest {
        val session = files.connect(1).sessionId
        val folder = httpError { files.listFiles(session, "/gone") }
        assertEquals(404, folder.httpStatus)
        assertTrue(folder.responseBody.orEmpty().contains("\"listFailed\":true"))
        assertEquals(404, httpError { files.readFile(session, "/etc/gone") }.httpStatus)
    }

    @Test
    fun aFileWithColourCodes_arrivesAsBase64() = runTest {
        val session = files.connect(1).sessionId
        val log = files.readFile(session, "/opt/app/build.log")
        assertEquals("base64", log.encoding)
        assertTrue(String(Base64.getDecoder().decode(log.content)).startsWith("\u001b[32mok"))
        assertEquals("base64", files.readFile(session, "/opt/app/bell.txt").encoding)
        assertEquals("utf8", files.readFile(session, "/opt/app/notes.txt").encoding)
    }

    @Test
    fun aHugeFileAndALockedFolder_areRefused() = runTest {
        val session = files.connect(1).sessionId
        val huge = httpError { files.readFile(session, "/opt/app/disk.img") }
        assertEquals(400, huge.httpStatus)
        assertTrue(huge.responseBody.orEmpty().contains("\"tooLarge\":true"))
        assertEquals(403, httpError { files.listFiles(session, "/lost+found") }.httpStatus)
    }

    @Test
    fun theLab_hasNeitherDockerNorMetrics() = runTest {
        assertTrue(httpError { docker.connectSsh(5) }.responseBody.orEmpty().contains("DOCKER_DISABLED"))
        assertTrue(files.listFiles(files.connect(5).sessionId, "/").isNotEmpty())

        val repo = HomelabRepositoryImpl(termix)
        assertTrue(repo.refreshDashboard().isSuccess)
        assertTrue(repo.refreshHostLiveMetrics(5).isFailure)
        assertNull(repo.liveMetricsByHost.value[5])
        val core = repo.refreshHostLiveMetrics(1).getOrThrow()
        assertEquals(TestFixtures.liveMetrics(1).cpuPercent, core.cpuPercent)
        assertNotNull("the disk comes from the summary", core.diskPercent)
    }

    @Test
    fun aHostThatIsOff_andAnOldSession_areErrors() = runTest {
        assertEquals(500, httpError { docker.connectSsh(4) }.httpStatus)
        assertEquals(500, httpError { files.connect(3) }.httpStatus)
        assertEquals(400, httpError { docker.listContainers("gone", all = true) }.httpStatus)
        assertEquals(400, httpError { files.listFiles("gone", "/") }.httpStatus)
    }
}
