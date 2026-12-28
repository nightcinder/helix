package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.api.DesktopProxy
import com.onyxlens.helix.core.api.DesktopProxyFactory
import com.onyxlens.helix.core.api.SelkiesApi
import com.onyxlens.helix.core.api.SelkiesCloseResult
import com.onyxlens.helix.core.api.SelkiesLaunchResult
import com.onyxlens.helix.core.model.DesktopFailure
import kotlinx.coroutines.CompletableDeferred

internal class FakeSelkiesApi : SelkiesApi {
    val launches = mutableListOf<Long>()
    val closes = mutableListOf<String>()
    val events = mutableListOf<String>()
    var counter = 0
    var gate: CompletableDeferred<Unit>? = null
    var failure: Throwable? = null
    var closeFailure: Throwable? = null
    var closeGate: CompletableDeferred<Unit>? = null

    override suspend fun launch(hostId: Long): SelkiesLaunchResult {
        launches += hostId
        events += "launch:$hostId"
        gate?.await()
        failure?.let { throw it }
        counter++
        return SelkiesLaunchResult(token = "token-$counter", managed = false)
    }

    override suspend fun close(token: String): SelkiesCloseResult {
        closeGate?.await()
        closes += token
        events += "close:$token"
        closeFailure?.let { throw it }
        return SelkiesCloseResult(closed = true)
    }
}

internal class FakeDesktopProxy(
    override val token: String,
    override val pageUrl: String,
    override val port: Int,
    val onFailure: (DesktopFailure) -> Unit,
) : DesktopProxy {
    var closed = false
    override fun close() {
        closed = true
    }
}

internal class FakeDesktopProxyFactory : DesktopProxyFactory {
    val proxies = mutableListOf<FakeDesktopProxy>()
    var openFailure: Throwable? = null

    override fun open(token: String, onFailure: (DesktopFailure) -> Unit): DesktopProxy {
        openFailure?.let { throw it }
        val proxy = FakeDesktopProxy(
            token = token,
            pageUrl = "http://127.0.0.1:4321/plugin-api/selkies/s/$token/",
            port = 4321,
            onFailure = onFailure,
        )
        proxies += proxy
        return proxy
    }
}
