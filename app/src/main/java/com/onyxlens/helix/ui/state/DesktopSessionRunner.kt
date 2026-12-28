package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.api.DesktopProxy
import com.onyxlens.helix.core.api.DesktopProxyFactory
import com.onyxlens.helix.core.api.SelkiesApi
import com.onyxlens.helix.core.model.DesktopFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Launches, tracks and closes the sessions of one [DesktopViewModel]. */
internal class DesktopSessionRunner(
    internal val state: MutableStateFlow<DesktopUiState>,
    internal val api: SelkiesApi,
    internal val proxyFactory: DesktopProxyFactory,
    internal val scope: CoroutineScope,
    internal val closeScope: CoroutineScope,
) {
    internal val jobs = HashMap<Long, Job>()
    internal val proxies = HashMap<Long, DesktopProxy>()
    internal val attempts = HashMap<Long, Int>()

    fun start(hostId: Long, hostName: String, oldToken: String?) {
        cancelJob(hostId)
        closeHostProxy(hostId)
        val attempt = nextAttempt(hostId)
        state.update {
            it.copy(sessions = it.sessions + (hostId to DesktopSession.Launching(hostId, hostName, oldToken)))
        }
        jobs[hostId] = scope.launch {
            closeOldToken(oldToken)
            launchBody(hostId, hostName, attempt)
        }
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // A failed sign-in stays on screen as a message.
    fun startAfterSignIn(hostId: Long, hostName: String, oldToken: String?, signIn: suspend () -> Boolean) {
        cancelJob(hostId)
        closeHostProxy(hostId)
        val attempt = nextAttempt(hostId)
        state.update {
            it.copy(sessions = it.sessions + (hostId to DesktopSession.Launching(hostId, hostName, oldToken)))
        }
        jobs[hostId] = scope.launch {
            val signedIn = try {
                signIn()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (!signedIn) {
                if (attempts[hostId] == attempt) {
                    setFailed(
                        hostId,
                        hostName,
                        DesktopFailure(DesktopFailure.Kind.SIGNED_OUT, "The sign-in did not unlock it. Try it again."),
                        oldToken,
                        null,
                    )
                }
                return@launch
            }
            closeOldToken(oldToken)
            launchBody(hostId, hostName, attempt)
        }
    }

    fun closeSession(hostId: Long) {
        cancelJob(hostId)
        val session = state.value.sessions[hostId]
        closeHostProxy(hostId)
        state.update {
            it.copy(
                sessions = it.sessions - hostId,
                activeHostId = if (it.activeHostId == hostId) null else it.activeHostId,
            )
        }
        session?.tokenOrNull()?.let { closeTokenAsync(it) }
    }

    fun closeAll() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        attempts.keys.toList().forEach { nextAttempt(it) }
        val sessions = state.value.sessions.values.toList()
        closeAllProxies()
        state.value = DesktopUiState()
        sessions.forEach { session -> session.tokenOrNull()?.let { closeTokenAsync(it) } }
    }

    fun cancelAll() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
    }
}
