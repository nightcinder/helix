package com.onyxlens.helix.tailnet

import com.onyxlens.helix.stream.nv.NvHttp
import helixtsnet.Helixtsnet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

internal const val LOOPBACK = "127.0.0.1"
internal const val TAILNET_UNAVAILABLE = "Off-LAN access is unavailable. This build has no Tailscale host configured."

data class TailnetStatus(
    val state: String = "Stopped",
    val loginUrl: String = "",
    val error: IOException? = null,
    val loginRequests: Int = 0,
)

internal interface TailnetAccess {
    suspend fun prepareStream()
    fun openStreamForward(protocol: String, port: Int)
    fun closeStreamForward(protocol: String, port: Int)
}

/** Owns one persistent node per app process. Only start it when a caller needs the tailnet. */
internal class TailnetNode(
    private val host: String,
    private val stateDir: File,
    private val scope: CoroutineScope,
) : TailnetAccess {
    private val lock = Mutex()
    private val status = MutableStateFlow(TailnetStatus())
    val state: StateFlow<TailnetStatus> = status.asStateFlow()

    private var monitor: Job? = null
    private var pairingReady = false

    private suspend fun requireReady() {
        if (host.isBlank()) throw IOException(TAILNET_UNAVAILABLE)
        lock.withLock {
            if (monitor?.isActive != true) {
                status.value = TailnetStatus(state = "Starting")
                monitor = scope.launch(Dispatchers.IO) {
                    if (startNode()) monitorNode()
                }
            }
        }
        val current = withTimeoutOrNull(START_TIMEOUT_MS) {
            state.first { it.state == "Running" || it.loginUrl.isNotBlank() || it.error != null }
        }
        val failure = when {
            current == null -> IOException("Tailscale is still starting. Try again shortly.")
            current.loginUrl.isNotBlank() -> {
                status.update { it.copy(loginRequests = it.loginRequests + 1) }
                IOException("Sign in to Tailscale, then try again.")
            }
            else -> current.error
        }
        if (failure != null) throw failure
    }

    // Gomobile exposes errors returned by Go as java.lang.Exception.
    @Suppress("TooGenericExceptionCaught")
    private fun startNode(): Boolean = try {
        Helixtsnet.start(stateDir.path, "helix-android")
        true
    } catch (e: Exception) {
        status.value = TailnetStatus(error = IOException("Could not start the embedded Tailscale node.", e))
        false
    } catch (e: LinkageError) {
        status.value = TailnetStatus(error = IOException("This device could not load the embedded Tailscale node.", e))
        false
    }

    private suspend fun monitorNode() {
        try {
            while (true) {
                val current = Helixtsnet.state()
                val login = if (current == "NeedsLogin") Helixtsnet.loginURL() else ""
                status.update { it.copy(state = current, loginUrl = login) }
                delay(POLL_INTERVAL_MS)
            }
        } finally {
            Helixtsnet.stop()
            pairingReady = false
        }
    }

    override suspend fun prepareStream() {
        requireReady()
        lock.withLock {
            if (pairingReady) return
            openStreamForward("tcp", NvHttp.DEFAULT_HTTP_PORT)
            try {
                openStreamForward("tcp", NvHttp.DEFAULT_HTTPS_PORT)
                pairingReady = true
            } finally {
                if (!pairingReady) closeStreamForward("tcp", NvHttp.DEFAULT_HTTP_PORT)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught") // Gomobile maps Go errors to Exception.
    override fun openStreamForward(protocol: String, port: Int) {
        try {
            Helixtsnet.forward(protocol, port.toLong(), host, port.toLong())
        } catch (e: Exception) {
            throw IOException("Could not bind the Tailscale $protocol relay on port $port.", e)
        }
    }

    override fun closeStreamForward(protocol: String, port: Int) {
        Helixtsnet.stopForward(protocol, port.toLong())
    }
    private companion object {
        const val POLL_INTERVAL_MS = 1_000L
        const val START_TIMEOUT_MS = 12_000L
    }
}
