package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.DesktopFailure
import com.onyxlens.helix.core.model.HostPluginSettings
import com.onyxlens.helix.core.model.SelkiesHostSettings
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.FakeAuthManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DesktopViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeSelkiesApi()
    private val factory = FakeDesktopProxyFactory()
    private val auth = FakeAuthManager()
    private val closeScope = CoroutineScope(Dispatchers.Unconfined)
    private val host = TermixHost(
        id = 4,
        name = "box",
        ip = "192.0.2.4",
        pluginSettings = HostPluginSettings(SelkiesHostSettings(enableSelkies = true)),
    )
    private val plainHost = TermixHost(id = 5, name = "plain", ip = "192.0.2.5")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        auth._sessionState.value = AuthSessionState(isAuthenticated = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun open_reusesTheSessionAndNeverLaunchesTwiceForOneHost() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        vm.open(host)
        vm.open(host)
        advanceUntilIdle()
        assertEquals(listOf(4L), api.launches)
        assertEquals(1, factory.proxies.size)
        assertTrue(vm.uiState.value.session(4) is DesktopSession.Ready)
        assertEquals(4L, vm.uiState.value.activeHostId)
        vm.open(host)
        advanceUntilIdle()
        assertEquals(listOf(4L), api.launches)
        assertEquals(1, factory.proxies.size)
    }

    @Test
    fun deactivateHidesWithoutClosingAndOpenReattachesTheSameSession() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        vm.open(host)
        advanceUntilIdle()
        val proxy = factory.proxies.single()
        vm.deactivate()
        assertEquals(null, vm.uiState.value.activeHostId)
        assertTrue(vm.uiState.value.session(4) is DesktopSession.Ready)
        assertFalse(proxy.closed)
        vm.activate(4)
        assertEquals(4L, vm.uiState.value.activeHostId)
        vm.deactivate()
        vm.open(host)
        advanceUntilIdle()
        assertEquals(4L, vm.uiState.value.activeHostId)
        assertEquals(listOf(4L), api.launches)
        assertEquals(1, factory.proxies.size)
    }

    @Test
    fun hostWithoutDesktopOffer_isIgnored() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        vm.open(plainHost)
        advanceUntilIdle()
        assertTrue(api.launches.isEmpty())
        assertTrue(vm.uiState.value.sessions.isEmpty())
        assertEquals(null, vm.uiState.value.activeHostId)
    }

    @Test
    fun launchFailure_showsUnreachableAndRetryLaunchesAgain() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        api.failure = TermixApiException.NetworkError("Could not reach Termix")
        vm.open(host)
        advanceUntilIdle()
        val failed = vm.uiState.value.session(4) as DesktopSession.Failed
        assertEquals(DesktopFailure.Kind.UNREACHABLE, failed.failure.kind)
        assertEquals("Could not reach Termix", failed.failure.detail)
        api.failure = null
        vm.retry(4)
        advanceUntilIdle()
        assertEquals(listOf(4L, 4L), api.launches)
        assertTrue(vm.uiState.value.session(4) is DesktopSession.Ready)
    }

    @Test
    fun signedOut_showsSignInAgainAndRetriesAfterUnlock() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        api.failure = TermixApiException.Unauthorized()
        vm.open(host)
        advanceUntilIdle()
        val failed = vm.uiState.value.session(4) as DesktopSession.Failed
        assertEquals(DesktopFailure.Kind.SIGNED_OUT, failed.failure.kind)
        api.failure = null
        vm.signInAgain(4)
        advanceUntilIdle()
        assertEquals(listOf(4L, 4L), api.launches)
        assertTrue(vm.uiState.value.session(4) is DesktopSession.Ready)
    }

    @Test
    fun signInAgainFailure_keepsTheSignInAgainMessage() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        api.failure = TermixApiException.Unauthorized()
        vm.open(host)
        advanceUntilIdle()
        auth.handleDataExpiredByHandFails = true
        vm.signInAgain(4)
        advanceUntilIdle()
        val failed = vm.uiState.value.session(4) as DesktopSession.Failed
        assertEquals(DesktopFailure.Kind.SIGNED_OUT, failed.failure.kind)
        assertEquals("The sign-in did not unlock it. Try it again.", failed.failure.detail)
        assertEquals(listOf(4L), api.launches)
        assertEquals(0, auth.handleDataExpiredCalls)
        assertEquals(1, auth.handleDataExpiredByHandCalls)

        // The next tap tries again rather than reusing the cached failure.
        auth.handleDataExpiredByHandFails = false
        api.failure = null
        vm.signInAgain(4)
        advanceUntilIdle()
        assertEquals(2, auth.handleDataExpiredByHandCalls)
        assertTrue(vm.uiState.value.session(4) is DesktopSession.Ready)
    }

    @Test
    fun proxyFailure_stopsProxyAndRetryClosesOldTokenFirst() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        vm.open(host)
        advanceUntilIdle()
        val proxy = factory.proxies.single()
        proxy.onFailure(DesktopFailure(DesktopFailure.Kind.PAGE_FAILED, "The desktop page did not load."))
        advanceUntilIdle()
        assertTrue(proxy.closed)
        val failed = vm.uiState.value.session(4) as DesktopSession.Failed
        assertEquals(DesktopFailure.Kind.PAGE_FAILED, failed.failure.kind)
        assertEquals("token-1", failed.token)
        vm.retry(4)
        advanceUntilIdle()
        assertEquals(listOf("close:token-1", "launch:4"), api.events.takeLast(2))
        val ready = vm.uiState.value.session(4) as DesktopSession.Ready
        assertEquals("token-2", ready.token)
    }

    @Test
    fun pageFailure_closesProxyAndShowsPageFailed() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        vm.open(host)
        advanceUntilIdle()
        val proxy = factory.proxies.single()
        vm.pageFailed(4, "token-1")
        advanceUntilIdle()
        assertTrue(proxy.closed)
        val failed = vm.uiState.value.session(4) as DesktopSession.Failed
        assertEquals(DesktopFailure.Kind.PAGE_FAILED, failed.failure.kind)
        assertEquals("token-1", failed.token)
    }

    @Test
    fun rendererDeath_reloadKeepsTokenAndPageWithoutASecondLaunch() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        vm.open(host)
        advanceUntilIdle()
        val proxy = factory.proxies.single()
        vm.rendererDied(4, "token-1")
        val failed = vm.uiState.value.session(4) as DesktopSession.Failed
        assertEquals(DesktopFailure.Kind.RENDERER_DIED, failed.failure.kind)
        assertFalse(proxy.closed)
        vm.reload(4)
        val ready = vm.uiState.value.session(4) as DesktopSession.Ready
        assertEquals("token-1", ready.token)
        assertEquals(1, ready.generation)
        assertEquals(proxy.pageUrl, ready.pageUrl)
        assertEquals(1, api.launches.size)
        assertFalse(proxy.closed)
    }

    @Test
    fun closeDuringASlowLaunch_cancelsTheCallAndLeavesNothingRunning() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        val gate = CompletableDeferred<Unit>()
        api.gate = gate
        vm.open(host)
        advanceUntilIdle()
        assertEquals(4L, vm.uiState.value.activeHostId)
        assertTrue(vm.uiState.value.session(4) is DesktopSession.Launching)

        vm.close(4)
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(4L), api.launches)
        assertTrue(api.closes.isEmpty())
        assertTrue(factory.proxies.isEmpty())
        assertTrue(vm.uiState.value.sessions.isEmpty())
        assertEquals(null, vm.uiState.value.activeHostId)
    }

    @Test
    fun closeWhileOldTokenIsClosing_stillClosesTheOldSession() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        vm.open(host)
        advanceUntilIdle()
        factory.proxies.single().onFailure(DesktopFailure(DesktopFailure.Kind.PAGE_FAILED))
        advanceUntilIdle()
        val gate = CompletableDeferred<Unit>()
        api.closeGate = gate
        vm.retry(4)
        advanceUntilIdle()
        vm.close(4)
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(api.closes.contains("token-1"))
        assertTrue(vm.uiState.value.sessions.isEmpty())
    }

    @Test
    fun closeAndSignOut_closeProxiesAndServerSessions() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        vm.open(host)
        advanceUntilIdle()
        val first = factory.proxies.single()
        vm.close(4)
        advanceUntilIdle()
        assertTrue(first.closed)
        assertTrue(vm.uiState.value.sessions.isEmpty())
        assertEquals(null, vm.uiState.value.activeHostId)
        assertTrue(api.closes.contains("token-1"))
        vm.close(4)
        advanceUntilIdle()
        assertEquals(1, api.closes.count { it == "token-1" })
        vm.open(host)
        advanceUntilIdle()
        val second = factory.proxies.last()
        auth._sessionState.value = AuthSessionState(isAuthenticated = false)
        advanceUntilIdle()
        assertTrue(second.closed)
        assertTrue(vm.uiState.value.sessions.isEmpty())
        assertTrue(api.closes.contains("token-2"))
    }
    @Test
    fun openWithoutTakingMainArea_launchesForAWingPanel() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        vm.open(host, takeMainArea = false)
        advanceUntilIdle()
        assertEquals(listOf(4L), api.launches)
        assertTrue(vm.uiState.value.session(4) is DesktopSession.Ready)
        assertEquals(null, vm.uiState.value.activeHostId)
    }

}
