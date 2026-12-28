package com.onyxlens.helix.api

import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.TermixApiException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WorkspaceSftpTransferSessionTest {

    private lateinit var fakeSftpApi: WorkspaceTreeRepositoryTest.FakeSftpApi
    private lateinit var repository: WorkspaceTreeRepositoryImpl
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        fakeSftpApi = WorkspaceTreeRepositoryTest.FakeSftpApi()
        repository = WorkspaceTreeRepositoryImpl(
            dockerApi = WorkspaceTreeRepositoryTest.FakeDockerApi(),
            sftpApi = fakeSftpApi,
            ioDispatcher = testDispatcher,
        )
    }

    @Test
    fun transferringToTheSameHostTwiceReusesItsSession_andClearWorkspaceDropsIt() = runTest(testDispatcher) {
        fakeSftpApi.uniqueSessions = true
        assertTrue(repository.transferSftpFileToHost(4L, "/srv/a", 5L, "/srv/b").isSuccess)
        val destinationSession = repository.sftpSessionsByHost.value[5L]
        assertNotNull(destinationSession)
        assertEquals(2, fakeSftpApi.connectCount)

        assertTrue(repository.transferSftpFileToHost(4L, "/srv/a", 5L, "/srv/b").isSuccess)
        assertEquals(2, fakeSftpApi.connectCount)
        assertEquals(destinationSession, repository.sftpSessionsByHost.value[5L])

        repository.clearWorkspace()
        assertNull(repository.sftpSessionsByHost.value[5L])
        assertTrue(repository.transferSftpFileToHost(4L, "/srv/a", 5L, "/srv/b").isSuccess)
        assertEquals(4, fakeSftpApi.connectCount)
        assertNotNull(repository.sftpSessionsByHost.value[5L])
    }

    @Test
    fun transferWhenDestinationCannotConnect_failsBeforeTransfer() = runTest(testDispatcher) {
        fakeSftpApi.entriesByPath["/srv"] = listOf(SftpEntry(name = "a", path = "/srv/a"))
        assertTrue(repository.browseSftpDirectory(4L, "/srv").isSuccess)
        fakeSftpApi.connectFailure = TermixApiException.HttpError(
            httpStatus = 404,
            responseBody = """{"error":"Host not found"}""",
        )

        val result = repository.transferSftpFileToHost(4L, "/srv/a", 5L, "/srv/b")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is TermixApiException)
        assertEquals(2, fakeSftpApi.connectCount)
        assertEquals(0, fakeSftpApi.transferCalls)
        assertNull(repository.sftpSessionsByHost.value[5L])
    }

    @Test
    fun transferWithLostDestinationSession_reconnectsOnlyTheDestination() = runTest(testDispatcher) {
        fakeSftpApi.uniqueSessions = true
        assertTrue(repository.transferSftpFileToHost(4L, "/srv/a", 5L, "/srv/b").isSuccess)
        val sourceSession = repository.sftpSessionsByHost.value[4L]
        val destinationSession = repository.sftpSessionsByHost.value[5L]
        assertNotNull(destinationSession)
        fakeSftpApi.invalidSessionIds += destinationSession!!.sessionId

        assertTrue(repository.transferSftpFileToHost(4L, "/srv/a", 5L, "/srv/b").isSuccess)
        assertEquals(3, fakeSftpApi.connectCount)
        assertEquals(sourceSession, repository.sftpSessionsByHost.value[4L])
        assertTrue(repository.sftpSessionsByHost.value[5L]?.sessionId != destinationSession.sessionId)
    }
}
