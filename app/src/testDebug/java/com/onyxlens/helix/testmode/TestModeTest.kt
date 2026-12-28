package com.onyxlens.helix.testmode

import android.app.Application
import com.onyxlens.helix.api.DockerApiClient
import com.onyxlens.helix.api.HomelabRepositoryImpl
import com.onyxlens.helix.api.SftpApiClient
import com.onyxlens.helix.api.TermixApiClient
import com.onyxlens.helix.api.WorkspaceTreeRepositoryImpl
import com.onyxlens.helix.core.model.AuthPhase
import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalProblem
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.model.TerminalTarget
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.spatial.DisplayEnvironmentProbe
import com.onyxlens.helix.core.spatial.ExternalDisplayDescriptor
import com.onyxlens.helix.core.spatial.UsbDeviceDescriptor
import com.onyxlens.helix.core.spatial.WorkspaceDisplayBackend
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.di.AppContainer
import java.lang.reflect.Proxy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TestModeTest {

    private class FakeProbe(
        private val displays: List<ExternalDisplayDescriptor> = emptyList(),
    ) : DisplayEnvironmentProbe {
        override fun hasSystemFeature(featureName: String): Boolean = false
        override fun connectedUsbDevices(): List<UsbDeviceDescriptor> = emptyList()
        override fun externalPresentationDisplays(): List<ExternalDisplayDescriptor> = displays
    }

    private val overlay = ExternalDisplayDescriptor(displayId = 2, name = "Overlay #1")

    @Test
    fun namedDisplayProbe_renamesOnlyTheFirstDisplayAndKeepsItsId() {
        val second = ExternalDisplayDescriptor(displayId = 5, name = "Other")
        val probe = NamedDisplayProbe(FakeProbe(listOf(overlay, second)), "URXR ONE")
        assertEquals(
            listOf(ExternalDisplayDescriptor(2, "URXR ONE"), second),
            probe.externalPresentationDisplays(),
        )
    }

    @Test
    fun namedDisplayProbe_withNoPresentationDisplayReportsNone() {
        assertTrue(NamedDisplayProbe(FakeProbe(), "URXR ONE").externalPresentationDisplays().isEmpty())
    }

    @Test
    fun detector_withNamedProbe_seesUrxrGlassesOnTheRealDisplayId() {
        val backend = DisplayBackendDetector(NamedDisplayProbe(FakeProbe(listOf(overlay)), "URXR ONE")).detect()
        assertTrue(backend is WorkspaceDisplayBackend.Urxr3Dof)
        backend as WorkspaceDisplayBackend.Urxr3Dof
        assertEquals(2, backend.displayId)
        assertFalse(backend.viaUsb)
    }

    @Test
    fun detector_withoutOverride_stillTreatsAGenericDisplayAsPlainExternal() {
        val backend = DisplayBackendDetector(FakeProbe(listOf(overlay))).detect()
        assertTrue(backend is WorkspaceDisplayBackend.ExternalPresentation)
    }

    @Test
    fun productionGlassesNameListStaysShort() {
        assertEquals(setOf("urxr one"), DisplayBackendDetector.XR_GLASSES_DISPLAY_NAMES.keys)
    }

    @Test
    fun testMode_usesTheSampleHouse() {
        val base = Proxy.newProxyInstance(
            AppContainer::class.java.classLoader,
            arrayOf(AppContainer::class.java),
        ) { _, _, _ -> null } as AppContainer
        val container = TestAppContainer(base, Application(), null)
        assertTrue(container.houseEnabled)
        assertTrue(container.houseSource is SampleHouse)
    }

    @Test
    fun wrap_withoutALaunchIntentReturnsTheBaseContainer() {
        val base = Proxy.newProxyInstance(
            AppContainer::class.java.classLoader,
            arrayOf(AppContainer::class.java),
        ) { _, _, _ -> null } as AppContainer
        assertSame(base, TestMode.wrap(base, Application(), null))
        assertFalse(TestMode.isRequested(null))
        assertNull(TestMode.displayNameOverride(null))
    }

    @Test
    fun fakeAuth_startsSignedInAndSignsBackInWithoutAPasskey() = runTest {
        val auth = FakeAuthManager()
        assertTrue(auth.sessionState.value.isAuthenticated)
        assertEquals(AuthPhase.AUTHENTICATED, auth.sessionState.value.phase)
        auth.signOut()
        assertFalse(auth.sessionState.value.isAuthenticated)
        assertTrue(auth.signInWithPasskey().getOrThrow().isAuthenticated)
    }

    @Test
    fun homelabRepository_loadsTheFakeHostsMetricsAndWolDevices() = runTest {
        val client = TermixApiClient(FakeTermixServer.client(FakeTermixServer()), FakeTermixServer.BASE_URL)
        val repo = HomelabRepositoryImpl(FakeTermixApi(client), StandardTestDispatcher(testScheduler))
        assertTrue(repo.refreshDashboard().isSuccess)
        assertEquals(listOf("core", "nas", "desktop", "edge", "lab"), repo.hosts.value.map { it.name })
        assertEquals(1, repo.wolDevices.value.size)
        assertEquals(2, repo.snippets.value.size)
        assertEquals(3, repo.healthSummary.value?.healthyCount)
    }

    @Test
    fun workspaceRepository_buildsTheFakeDockerTree() = runTest {
        val http = FakeTermixServer.client(FakeTermixServer())
        val repo = WorkspaceTreeRepositoryImpl(
            DockerApiClient(http, FakeTermixServer.BASE_URL),
            SftpApiClient(http, FakeTermixServer.BASE_URL),
            StandardTestDispatcher(testScheduler),
        )
        assertTrue(repo.openHost(1).isSuccess)
        assertEquals(listOf("legacy", "media", "monitoring"), repo.stacksByHost.value.getValue(1).map { it.name })
        assertEquals(7, repo.containersByHost.value.getValue(1).size)
        assertEquals(listOf("etc", "lost+found", "opt", "srv"), repo.browseSftpDirectory(1, "/").getOrThrow().map { it.name })
    }

    @Test
    fun monitoring_reportsFixedAlertsAndPerHostUpState() = runTest {
        val repo = FakeMonitoringRepository()
        val snapshot = repo.refresh(TestFixtures.hosts).getOrThrow()
        assertEquals(5, snapshot.alerts.size)
        assertEquals(5, snapshot.hostUpByKey.size)
        assertEquals(3, snapshot.hostUpByKey.count { it.value })
        assertEquals(2, snapshot.hostMetricsByKey.size)
        assertSame(snapshot, repo.snapshot.value)
    }

    @Test
    fun terminal_connectsAndAnswersCommands() = runTest(UnconfinedTestDispatcher()) {
        val transport = FakeTerminalTransport()
        val events = mutableListOf<TerminalEvent>()
        val job = launch { transport.events.toList(events) }
        transport.connect(
            TerminalSessionConfig(tabId = "t1", target = TerminalTarget.SshHost(hostId = 1, hostName = "core")),
        )
        transport.sendInput("t1", "hostname\r")
        job.cancel()
        val states = events.filterIsInstance<TerminalEvent.StateChanged>().map { it.state }
        assertEquals(listOf(TerminalConnectionState.Connecting, TerminalConnectionState.Connected), states)
        val text = events.filterIsInstance<TerminalEvent.Output>().joinToString("") { it.data }
        assertTrue(text.contains("admin@core:~$ "))
        assertTrue(text.contains("hostname\r\ncore\r\n"))
    }

    /** The states a tab went through, after [act] on an open tab on [host]. */
    private fun terminalStates(
        host: String,
        act: suspend TestScope.(FakeTerminalTransport) -> Unit,
    ): List<TerminalEvent.StateChanged> {
        val events = mutableListOf<TerminalEvent>()
        runTest(UnconfinedTestDispatcher()) {
            val transport = FakeTerminalTransport(backgroundScope)
            backgroundScope.launch { transport.events.toList(events) }
            transport.connect(
                TerminalSessionConfig(tabId = "t1", target = TerminalTarget.SshHost(hostId = 1, hostName = host)),
            )
            act(transport)
        }
        return events.filterIsInstance<TerminalEvent.StateChanged>().drop(1)
    }

    @Test
    fun terminal_showsEachWayASessionCanFail() {
        val refused = terminalStates("lab") {}
        assertEquals(listOf(TerminalProblem.REFUSED), refused.map { it.problem })

        val off = terminalStates("desktop") { advanceTimeBy(5_000) }
        assertEquals(listOf(TerminalProblem.REFUSED), off.map { it.problem })

        val code = terminalStates("core") { it.sendInput("t1", "code\r") }
        assertEquals(TerminalProblem.CODE_WANTED, code.last().problem)

        val ended = terminalStates("core") { it.sendInput("t1", "exit\r") }
        assertEquals(TerminalProblem.ENDED, ended.last().problem)
    }

    @Test
    fun terminal_aDropComesBack_andSigningInUnlocks() {
        val dropped = terminalStates("core") {
            it.sendInput("t1", "drop\r")
            advanceTimeBy(10_000)
        }
        assertEquals(listOf(0, 1, 2, 0), dropped.map { it.attempt })
        assertEquals(TerminalConnectionState.Connected, dropped.last().state)

        val locked = terminalStates("core") {
            it.sendInput("t1", "lock\r")
            assertEquals(TerminalConnectionState.DataExpired, it.lastState("t1")?.state)
            it.signInAgain()
            advanceTimeBy(5_000)
        }
        assertEquals(TerminalConnectionState.Connected, locked.last().state)
    }

    @Test
    fun shell_answersKnownAndUnknownCommands() {
        assertEquals("", FakeShell.respond("core", "  "))
        assertEquals("hi\r\n", FakeShell.respond("core", "echo hi"))
        assertTrue(FakeShell.respond("core", "rm -rf /").contains("not available"))
    }
}
