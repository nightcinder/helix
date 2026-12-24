package com.onyxlens.helix.ui.state

import com.onyxlens.helix.api.WorkspaceTreeRepositoryImpl
import com.onyxlens.helix.api.WorkspaceTreeRepositoryTest.FakeDockerApi
import com.onyxlens.helix.api.WorkspaceTreeRepositoryTest.FakeSftpApi
import com.onyxlens.helix.api.termixHttpError
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.SftpEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Every layout with the real repository: a refused login is not repeated, because a host can ban the address. */
@OptIn(ExperimentalCoroutinesApi::class)
class RefusedLoginTest {

    private val dispatcher = StandardTestDispatcher()
    private val docker = FakeDockerApi()
    private val files = FakeSftpApi()
    private val repository = WorkspaceTreeRepositoryImpl(docker, files, ioDispatcher = dispatcher)
    private val refused = termixHttpError(500, """{"success":false,"message":"authentication failed"}""")
    private lateinit var tree: TreeViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        tree = TreeViewModel(repository)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `in Workspace a refused login is tried once for each press`() = runTest(dispatcher) {
        docker.connectFailure = refused
        files.entriesByPath["/"] = listOf(SftpEntry(name = "srv", path = "/srv", isDirectory = true))
        val workspace = WorkspaceViewModel(repository)
        val presses = listOf<() -> Unit>(
            { workspace.selectHost(HOST) },
            { workspace.refresh() },
            { workspace.performContainerAction("c1", DockerContainerAction.START) },
            { workspace.performStackAction("media", DockerStackAction.UP) },
        )
        presses.forEachIndexed { before, press ->
            press()
            advanceUntilIdle()
            assertEquals("press ${before + 1}", before + 1, docker.connectCount)
        }
        val state = workspace.uiState.value
        assertEquals("authentication failed", state.errorMessage)
        assertFalse(state.isLoading)
        assertEquals("the files have a login of their own", listOf("srv"), state.sftpEntries.map { it.name })

        docker.connectFailure = null
        docker.containers = listOf(DockerContainer(id = "c1", name = "plex", state = "running"))
        workspace.refresh()
        advanceUntilIdle()
        assertNull(workspace.uiState.value.errorMessage)
        assertEquals(1, workspace.containersByHost.value[HOST]?.size)
    }

    @Test
    fun `in Tree a refused login is tried once for each press`() = runTest(dispatcher) {
        docker.connectFailure = refused
        val presses = listOf<() -> Unit>(
            { tree.loadHost(HOST) },
            { tree.containerAction(HOST, "c1", DockerContainerAction.START) },
            { tree.stackAction(HOST, "media", DockerStackAction.UP) },
        )
        presses.forEachIndexed { before, press ->
            press()
            advanceUntilIdle()
            assertEquals(before + 1, docker.connectCount)
            assertTrue("no longer busy", tree.uiState.value.loadingHosts.isEmpty())
        }
        assertTrue("authentication failed" in tree.uiState.value.message.orEmpty())
    }

    @Test
    fun `an action shows the containers after it, read once`() = runTest(dispatcher) {
        tree.loadHost(HOST)
        advanceUntilIdle()
        val reads = docker.listContainersCalls
        docker.containers = listOf(DockerContainer(id = "c1", name = "plex", state = "running"))
        tree.containerAction(HOST, "c1", DockerContainerAction.START)
        advanceUntilIdle()
        assertEquals(listOf("c1"), tree.uiState.value.containersByHost[HOST]?.map { it.id })
        assertEquals(reads + 1, docker.listContainersCalls)
    }

    @Test
    fun `an action that works still says when the containers cannot be read after it`() = runTest(dispatcher) {
        tree.loadHost(HOST)
        advanceUntilIdle()
        docker.listFailure = termixHttpError(500, """{"error":"Docker did not list them"}""")
        tree.containerAction(HOST, "c1", DockerContainerAction.STOP)
        advanceUntilIdle()
        assertTrue("Docker did not list them" in tree.uiState.value.message.orEmpty())
    }

    private companion object {
        const val HOST = 1L
    }
}
