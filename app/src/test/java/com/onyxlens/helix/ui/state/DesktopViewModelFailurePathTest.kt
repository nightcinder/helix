package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.DesktopFailure
import com.onyxlens.helix.core.model.HostPluginSettings
import com.onyxlens.helix.core.model.SelkiesHostSettings
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.FakeAuthManager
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
class DesktopViewModelFailurePathTest {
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
    fun proxyOpenFailure_closesTheServerTokenAndShowsRefused() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        factory.openFailure = IllegalStateException("Could not bind loopback")
        vm.open(host)
        advanceUntilIdle()
        val failed = vm.uiState.value.session(4) as DesktopSession.Failed
        assertEquals(DesktopFailure.Kind.REFUSED, failed.failure.kind)
        assertTrue(api.closes.contains("token-1"))
        assertTrue(factory.proxies.isEmpty())
    }

    @Test
    fun closeFailure_stillClearsTheProxySessionAndActiveHost() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        vm.open(host)
        advanceUntilIdle()
        val proxy = factory.proxies.single()
        api.closeFailure = IllegalStateException("close request failed")
        vm.close(4)
        advanceUntilIdle()
        assertTrue(proxy.closed)
        assertFalse(vm.uiState.value.sessions.containsKey(4))
        assertEquals(null, vm.uiState.value.activeHostId)
    }

    @Test
    fun signInAgain_triesAFreshByHandRecoveryNotTheBackgroundCache() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        api.failure = TermixApiException.Unauthorized()
        vm.open(host)
        advanceUntilIdle()
        val failed = vm.uiState.value.session(4) as DesktopSession.Failed
        assertEquals(DesktopFailure.Kind.SIGNED_OUT, failed.failure.kind)

        api.failure = null
        vm.signInAgain(4)
        advanceUntilIdle()

        assertEquals(0, auth.handleDataExpiredCalls)
        assertEquals(1, auth.handleDataExpiredByHandCalls)
        assertTrue(vm.uiState.value.session(4) is DesktopSession.Ready)
    }

    @Test
    fun pluginRefusal_mapsCodeToSafeWordsAndRetryCanTryAgain() = runTest(dispatcher) {
        val vm = DesktopViewModel(api, factory, auth, closeScope)
        api.failure = TermixApiException.HttpError(
            httpStatus = 409,
            errorCode = "websocket-mode-inactive",
            message = "container details that must not appear",
        )
        vm.open(host)
        advanceUntilIdle()
        val failed = vm.uiState.value.session(4) as DesktopSession.Failed
        assertEquals(DesktopFailure.Kind.REFUSED, failed.failure.kind)
        assertEquals("The desktop server is not in WebSocket mode.", failed.failure.detail)
        api.failure = null
        vm.retry(4)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.session(4) is DesktopSession.Ready)
    }
}
