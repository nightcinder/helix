package com.onyxlens.helix.ui.tree

import com.onyxlens.helix.api.WorkspaceTreeRepositoryImpl
import com.onyxlens.helix.api.WorkspaceTreeRepositoryTest.FakeDockerApi
import com.onyxlens.helix.api.WorkspaceTreeRepositoryTest.FakeSftpApi
import com.onyxlens.helix.api.termixHttpError
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.ui.state.TreeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Tree with the real repository: a login that is refused is not repeated, because a host can ban the address. */
@OptIn(ExperimentalCoroutinesApi::class)
class TreeDockerLoginTest {

    private val dispatcher = StandardTestDispatcher()
    private val docker = FakeDockerApi()
    private val repository = WorkspaceTreeRepositoryImpl(docker, FakeSftpApi(), ioDispatcher = dispatcher)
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
    fun `a refused login is tried once for each press`() = runTest(dispatcher) {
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
