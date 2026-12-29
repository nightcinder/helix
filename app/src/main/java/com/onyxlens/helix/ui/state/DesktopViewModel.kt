package com.onyxlens.helix.ui.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.onyxlens.helix.core.api.DesktopProxyFactory
import com.onyxlens.helix.core.api.SelkiesApi
import com.onyxlens.helix.core.auth.AuthManager
import com.onyxlens.helix.core.model.DesktopFailure
import com.onyxlens.helix.core.model.TermixHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Owns desktop sessions for one window. Shared by Panels and Tree so switching layouts reattaches the same
 * session instead of launching a second one. One launch per host at a time; close/retry/sign-out close cleanly.
 */
class DesktopViewModel(
    private val api: SelkiesApi,
    private val proxyFactory: DesktopProxyFactory,
    private val authManager: AuthManager,
    closeScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : ViewModel() {
    private val _uiState = MutableStateFlow(DesktopUiState())
    val uiState: StateFlow<DesktopUiState> = _uiState.asStateFlow()
    private val runner = DesktopSessionRunner(_uiState, api, proxyFactory, viewModelScope, closeScope)

    init {
        viewModelScope.launch {
            authManager.sessionState
                .map { it.isAuthenticated }
                .distinctUntilChanged()
                .drop(1)
                .collect { signedIn -> if (!signedIn) closeAll() }
        }
    }

    /**
     * Opens the desktop for [host] or reattaches the one already open. Never launches twice for one host. With
     * [takeMainArea] false the session stays in a wing panel and the Panels centre stream stays in front.
     */
    fun open(host: TermixHost, takeMainArea: Boolean = true) {
        if (!host.offersDesktop || host.id <= 0L) return
        if (takeMainArea) _uiState.update { it.copy(activeHostId = host.id) }
        val existing = _uiState.value.sessions[host.id]
        if (existing is DesktopSession.Ready || existing is DesktopSession.Launching) return
        runner.start(host.id, host.displayName, existing?.tokenOrNull())
    }

    fun activate(hostId: Long) {
        if (_uiState.value.sessions.containsKey(hostId)) {
            _uiState.update { it.copy(activeHostId = hostId) }
        }
    }

    /** The desktop leaves the Panels main area without ending its session; Open desktop reattaches it. */
    fun deactivate() {
        _uiState.update { it.copy(activeHostId = null) }
    }

    /** Renderer of the WebView died; keep the session/token and show Reload. */
    fun rendererDied(hostId: Long, token: String) {
        val ready = _uiState.value.sessions[hostId] as? DesktopSession.Ready ?: return
        if (ready.token != token) return
        val failed = DesktopSession.Failed(
            hostId = hostId,
            hostName = ready.hostName,
            failure = DesktopFailure(DesktopFailure.Kind.RENDERER_DIED),
            token = ready.token,
            pageUrl = ready.pageUrl,
            generation = ready.generation,
        )
        _uiState.update { it.copy(sessions = it.sessions + (hostId to failed)) }
    }

    /** The local page or a subresource failed to load in the WebView; Retry launches a fresh session. */
    fun pageFailed(hostId: Long, token: String) {
        val ready = _uiState.value.sessions[hostId] as? DesktopSession.Ready ?: return
        if (ready.token != token) return
        runner.closeHostProxy(hostId)
        val failed = DesktopSession.Failed(
            hostId = hostId,
            hostName = ready.hostName,
            failure = DesktopFailure(DesktopFailure.Kind.PAGE_FAILED),
            token = ready.token,
            pageUrl = ready.pageUrl,
            generation = ready.generation,
        )
        _uiState.update { it.copy(sessions = it.sessions + (hostId to failed)) }
    }

    /** After a renderer death, build a new WebView for the same session without launching another one. */
    fun reload(hostId: Long) {
        val failed = _uiState.value.sessions[hostId] as? DesktopSession.Failed
        val token = failed?.token
        val pageUrl = failed?.pageUrl
        if (failed != null && failed.failure.kind == DesktopFailure.Kind.RENDERER_DIED && token != null) {
            if (pageUrl != null) {
                val ready = DesktopSession.Ready(
                    hostId = hostId,
                    hostName = failed.hostName,
                    token = token,
                    pageUrl = pageUrl,
                    generation = failed.generation + 1,
                )
                _uiState.update { it.copy(sessions = it.sessions + (hostId to ready)) }
            }
        }
    }

    /** Retries a failed launch or page/socket load by closing the old session and launching a new one. */
    fun retry(hostId: Long) {
        val session = _uiState.value.sessions[hostId] ?: return
        runner.start(hostId, session.hostName, session.tokenOrNull())
    }

    /** Existing sign-in-again path: unlock the Termix sign-in, then launch a fresh session. */
    fun signInAgain(hostId: Long) {
        val session = _uiState.value.sessions[hostId] ?: return
        runner.startAfterSignIn(hostId, session.hostName, session.tokenOrNull()) {
            authManager.handleDataExpiredByHand().isSuccess
        }
    }

    /** Closes one session and forgets it. Safe to call twice or while launching. */
    fun close(hostId: Long) {
        runner.closeSession(hostId)
    }

    /** Closes every desktop session (sign-out or Activity teardown). */
    fun closeAll() {
        runner.closeAll()
    }

    override fun onCleared() {
        runner.closeAll()
        super.onCleared()
    }

    companion object {
        fun provideFactory(
            api: SelkiesApi,
            proxyFactory: DesktopProxyFactory,
            authManager: AuthManager,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                DesktopViewModel(api, proxyFactory, authManager) as T
        }
    }
}
