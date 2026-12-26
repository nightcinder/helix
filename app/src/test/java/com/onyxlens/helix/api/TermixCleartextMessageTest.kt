package com.onyxlens.helix.api

import com.onyxlens.helix.auth.InMemoryCryptoStore
import com.onyxlens.helix.auth.TermixAuthInterceptor
import com.onyxlens.helix.auth.TermixSessionStore
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.terminal.TermixWebSocketTerminalTransport
import com.onyxlens.helix.terminal.endOfFailure
import com.onyxlens.helix.ui.state.reasonOf
import com.onyxlens.helix.ui.state.userFacingErrorMessage
import com.onyxlens.helix.ui.terminal.terminalNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Someone already signed in with an `http://` address reads why nothing loads, not that the connection failed. */
class TermixCleartextMessageTest {
    private val server = MockWebServer()
    private lateinit var base: String
    private lateinit var client: OkHttpClient

    @Before
    fun setUp() {
        server.start()
        base = server.url("/").toString().trimEnd('/')
        val session = TermixSessionStore(InMemoryCryptoStore())
        client = OkHttpClient.Builder().addInterceptor(TermixAuthInterceptor(session, { base })).build()
    }

    @After
    fun tearDown() = server.shutdown()

    private suspend fun refused(call: suspend () -> Unit): TermixApiException.NetworkError {
        val failure = runCatching { call() }.exceptionOrNull()
        assertTrue("$failure", failure is TermixApiException.NetworkError)
        assertEquals(TermixAuthInterceptor.CLEARTEXT_REFUSED, failure!!.message)
        assertEquals("nothing went out", 0, server.requestCount)
        return failure as TermixApiException.NetworkError
    }

    @Test
    fun dashboard_saysToUseHttps() = runTest {
        refused { TermixApiClient(client, { base }).getHosts() }
    }

    @Test
    fun files_sayToUseHttps() = runTest {
        assertTrue(refused { SftpApiClient(client, { base }).connect(1) }.neverSent)
        refused { SftpApiClient(client, { base }).listFiles("session", "/") }
    }

    /** The connect never left the device, so it cannot count as a login on the host. */
    @Test
    fun docker_saysToUseHttps() = runTest {
        val connect = refused { DockerApiClient(client, { base }).connectSsh(1) }
        assertTrue(connect.neverSent)
        assertEquals(false, connect.mayHaveLoggedIn())
        refused { DockerApiClient(client, { base }).keepaliveSsh("session") }
    }

    @Test
    fun terminal_saysToUseHttps() = runTest {
        val ticket = refused { TermixApiClient(client, { base }).createWsTicket() }
        assertEquals(TermixAuthInterceptor.CLEARTEXT_REFUSED, endOfFailure("tab", ticket, status = null).message)
    }

    /** What the dashboard banner shows: the repository's lastError through userFacingErrorMessage. */
    @Test
    fun dashboardBanner_saysToUseHttps() = runTest {
        val repository = HomelabRepositoryImpl(TermixApiClient(client, { base }))
        assertTrue(repository.refreshDashboard().isFailure)
        assertEquals(TermixAuthInterceptor.CLEARTEXT_REFUSED, userFacingErrorMessage(repository.lastError.value))
        assertEquals("nothing went out", 0, server.requestCount)
    }

    /** What the containers and files of a host show: the failed result through reasonOf. */
    @Test
    fun hostContainersAndFiles_sayToUseHttps() = runTest {
        val repository =
            WorkspaceTreeRepositoryImpl(DockerApiClient(client, { base }), SftpApiClient(client, { base }))
        for (result in listOf(repository.openHost(1), repository.browseSftpDirectory(1, ""))) {
            assertEquals(TermixAuthInterceptor.CLEARTEXT_REFUSED, reasonOf(result.exceptionOrNull()!!))
        }
        assertEquals("nothing went out", 0, server.requestCount)
    }

    /** What the terminal panel shows, from the real transport. It runs on real threads, as OkHttp does. */
    @Test
    fun terminalPanel_saysToUseHttps() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val transport = TermixWebSocketTerminalTransport(
                client = client,
                termixApi = TermixApiClient(client, { base }),
                baseUrlProvider = { base },
                scope = scope,
            )
            val failed = async(start = CoroutineStart.UNDISPATCHED) {
                transport.events.filterIsInstance<TerminalEvent.StateChanged>().first { it.message != null }
            }
            val target = TerminalTarget.SshHost(hostId = 1, hostName = "core")
            transport.connect(TerminalSessionConfig("tab", target))
            val change = withTimeout(10_000) { failed.await() }
            val tab = TerminalTabState("tab", "core", target, change.state, errorMessage = change.message)
            val shown = terminalNotice(tab, slow = false, unsent = false)?.detail.orEmpty()
            assertTrue(shown, shown.startsWith(TermixAuthInterceptor.CLEARTEXT_REFUSED))
            assertEquals("nothing went out", 0, server.requestCount)
        } finally {
            scope.cancel()
        }
    }
}
