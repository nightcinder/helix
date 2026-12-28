package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.DesktopFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun DesktopSessionRunner.nextAttempt(hostId: Long): Int {
    val next = (attempts[hostId] ?: 0) + 1
    attempts[hostId] = next
    return next
}

internal fun DesktopSessionRunner.cancelJob(hostId: Long) {
    nextAttempt(hostId)
    jobs.remove(hostId)?.cancel()
}

@Suppress("TooGenericExceptionCaught") // Every launch failure becomes a safe session state.
internal suspend fun DesktopSessionRunner.launchBody(hostId: Long, hostName: String, attempt: Int) {
    var token: String? = null
    try {
        val result = api.launch(hostId)
        token = result.token
        if (attempts[hostId] != attempt) {
            closeOldToken(token)
            return
        }
        val proxy = proxyFactory.open(token) { failure ->
            scope.launch { onProxyFailure(hostId, token, failure) }
        }
        if (attempts[hostId] != attempt) {
            runCatching { proxy.close() }
            closeOldToken(token)
            return
        }
        proxies[hostId] = proxy
        state.update {
            it.copy(
                sessions = it.sessions + (hostId to DesktopSession.Ready(
                    hostId = hostId,
                    hostName = hostName,
                    token = token,
                    pageUrl = proxy.pageUrl,
                )),
            )
        }
    } catch (e: CancellationException) {
        token?.let { closeTokenAsync(it) }
        throw e
    } catch (e: Exception) {
        token?.let { closeTokenAsync(it) }
        if (attempts[hostId] == attempt) {
            setFailed(hostId, hostName, desktopLaunchFailure(e), null, null)
        }
    }
}

internal fun DesktopSessionRunner.onProxyFailure(hostId: Long, token: String, failure: DesktopFailure) {
    val ready = state.value.sessions[hostId] as? DesktopSession.Ready ?: return
    if (ready.token != token) return
    closeHostProxy(hostId)
    setFailed(hostId, ready.hostName, failure, token, null)
}

internal fun DesktopSessionRunner.setFailed(
    hostId: Long,
    hostName: String,
    failure: DesktopFailure,
    token: String?,
    pageUrl: String?,
) {
    val current = state.value.sessions[hostId]
    state.update {
        it.copy(
            sessions = it.sessions + (hostId to DesktopSession.Failed(
                hostId = hostId,
                hostName = hostName,
                failure = failure,
                token = token ?: current?.tokenOrNull(),
                pageUrl = pageUrl,
                generation = (current as? DesktopSession.Failed)?.generation ?: 0,
            )),
        )
    }
}

internal fun DesktopSessionRunner.closeHostProxy(hostId: Long) {
    proxies.remove(hostId)?.let { proxy -> runCatching { proxy.close() } }
}

internal fun DesktopSessionRunner.closeAllProxies() {
    proxies.values.toList().forEach { proxy -> runCatching { proxy.close() } }
    proxies.clear()
}

internal suspend fun DesktopSessionRunner.closeOldToken(token: String?) {
    if (token == null) return
    // A retry or close can cancel the launch job while the old token is being closed; the server session must
    // still end rather than wait for the plugin's idle timeout.
    withContext(NonCancellable) { runCatching { api.close(token) } }
}

internal fun DesktopSessionRunner.closeTokenAsync(token: String) {
    closeScope.launch { runCatching { api.close(token) } }
}
