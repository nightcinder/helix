package com.onyxlens.helix.tailnet

import com.onyxlens.helix.stream.nv.NvHttp
import helixtsnet.Helixtsnet
import kotlinx.coroutines.CoroutineDispatcher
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.Locale

internal const val LOOPBACK = "127.0.0.1"
internal const val TAILNET_UNAVAILABLE = "Off-LAN access is unavailable. This build has no Tailscale host configured."

/** Reason classes for a failed home relay check or dial. They name no address or host. */
enum class HomeRelayFailure(val key: String, val words: String) {
    REFUSED_PEER("refused_peer", "refused a peer that is not this app"),
    NAME_NOT_FOUND("name_not_found", "name not found"),
    TIMED_OUT("timed_out", "timed out"),
    CONNECTION_REFUSED("connection_refused", "connection refused"),
    OTHER("other", "other error"),
    ;

    companion object {
        fun fromKey(key: String): HomeRelayFailure? {
            val normalized = key.trim().lowercase(Locale.US)
            if (normalized.isEmpty()) return null
            return entries.firstOrNull { it.key == normalized } ?: OTHER
        }
    }
}

/** What the person reads when the home host answered no TCP connection through the node. */
internal fun homeUnavailableMessage(reason: HomeRelayFailure): String =
    "Tailscale is signed in, but the home server does not answer (${reason.words})."

data class TailnetStatus(
    val state: String = "Stopped",
    val loginUrl: String = "",
    val error: IOException? = null,
    val loginRequests: Int = 0,
    /** Set when the node is signed in but the home host did not answer its check or a relay dial. */
    val homeFailure: HomeRelayFailure? = null,
)

internal interface TailnetAccess {
    suspend fun prepareStream()
    fun openStreamForward(protocol: String, port: Int)
    fun closeStreamForward(protocol: String, port: Int)
}

/** Result of resolving the ephemeral loopback TCP relay (`127.0.0.1:<port>` -> `<homeHost>:443`). */
internal sealed class HomeForwardResolution {
    data class Ready(val localPort: Int) : HomeForwardResolution()
    data class Unavailable(val reason: String) : HomeForwardResolution()
}

/** Process-scoped tsnet access for off-LAN home services (Termix, Authentik, Prometheus, Grafana). */
internal interface HomeTailnetAccess {
    val hasHomeHost: Boolean
    val state: StateFlow<TailnetStatus>
    val currentHomeForwardPort: Int?
    fun ensureStarted(retryOnError: Boolean = false)
    fun awaitHomeForwardPort(timeoutMs: Long = TailnetNode.HOME_WAIT_TIMEOUT_MS): HomeForwardResolution
    fun onNetworkChanged()

    /**
     * If the home relay recorded a new dial failure, marks the home check failed and returns the
     * message for the person. Null when there is no new relay dial failure.
     */
    fun noteHomeRelayFailure(): String? = null
}

/** Thin wrapper around gomobile-generated [Helixtsnet] so [TailnetNode] is unit-testable on the JVM. */
internal interface TailnetBackend {
    fun start(stateDir: String, hostname: String)
    fun state(): String
    fun loginUrl(): String
    fun forward(protocol: String, localPort: Int, remoteHost: String, remotePort: Int): Int
    fun stopForward(protocol: String, port: Int)
    fun notifyNetworkChange()
    fun stop()
    fun checkHome(remoteHost: String, remotePort: Int): String
    fun forwardDialFailure(protocol: String, port: Int): String
    fun forwardDialFailureCount(protocol: String, port: Int): Long
}

internal object HelixtsnetBackend : TailnetBackend {
    override fun start(stateDir: String, hostname: String) = Helixtsnet.start(stateDir, hostname)
    override fun state(): String = Helixtsnet.state()
    override fun loginUrl(): String = Helixtsnet.loginURL()
    override fun forward(protocol: String, localPort: Int, remoteHost: String, remotePort: Int): Int =
        Helixtsnet.forward(protocol, localPort.toLong(), remoteHost, remotePort.toLong()).toInt()
    override fun stopForward(protocol: String, port: Int) = Helixtsnet.stopForward(protocol, port.toLong())
    override fun notifyNetworkChange() = Helixtsnet.notifyNetworkChange()
    override fun stop() = Helixtsnet.stop()
    override fun checkHome(remoteHost: String, remotePort: Int): String =
        Helixtsnet.checkHome(remoteHost, remotePort.toLong())
    override fun forwardDialFailure(protocol: String, port: Int): String =
        Helixtsnet.forwardDialFailure(protocol, port.toLong())
    override fun forwardDialFailureCount(protocol: String, port: Int): Long =
        Helixtsnet.forwardDialFailureCount(protocol, port.toLong())
}

/**
 * Owns one persistent embedded Tailscale node per app process, shared between off-LAN home HTTPS/WSS
 * relays ([homeHost]:[homePort]) and GameStream/clipboard relays ([host]).
 */
internal class TailnetNode(
    private val host: String,
    private val stateDir: File,
    private val scope: CoroutineScope,
    private val homeHost: String = "",
    private val homePort: Int = DEFAULT_HOME_PORT,
    private val backend: TailnetBackend = HelixtsnetBackend,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val homeWaitTimeoutMs: Long = HOME_WAIT_TIMEOUT_MS,
    private val pollIntervalMs: Long = POLL_INTERVAL_MS,
    private val clockMs: () -> Long = { System.nanoTime() / NANOS_PER_MS },
    private val startRetryCooldownMs: Long = START_RETRY_COOLDOWN_MS,
    private val homeRecheckCooldownMs: Long = HOME_RECHECK_COOLDOWN_MS,
) : TailnetAccess, HomeTailnetAccess {
    private val streamLock = Mutex()
    private val startLock = Any()
    private val homeForwardLock = Any()
    private val status = MutableStateFlow(TailnetStatus())
    override val state: StateFlow<TailnetStatus> = status.asStateFlow()

    override val hasHomeHost: Boolean
        get() = homeHost.isNotBlank()

    private var monitor: Job? = null
    private var pairingReady = false
    @Volatile
    private var homeForwardPort: Int? = null
    @Volatile
    private var lastStartFailureMs: Long = 0L

    private val homeReachability = HomeReachability(
        homeHost = homeHost,
        homePort = homePort,
        backend = backend,
        status = status,
        scope = scope,
        ioDispatcher = ioDispatcher,
        clockMs = clockMs,
        recheckCooldownMs = homeRecheckCooldownMs,
        openForward = { openOrReuseHomeForward() },
        currentPort = { homeForwardPort },
    )

    override val currentHomeForwardPort: Int?
        get() = homeForwardPort

    /**
     * Starts the node unless it is already starting. After a failed start, [retryOnError] (network change,
     * stream start) retries at once. Other callers (foreground refresh, home requests) retry only after
     * [startRetryCooldownMs], so a permanent start error cannot turn polling callers into a retry storm.
     */
    @Suppress("TooGenericExceptionCaught") // Gomobile maps Go errors to Exception.
    override fun ensureStarted(retryOnError: Boolean) {
        if (host.isBlank() && homeHost.isBlank()) return
        synchronized(startLock) {
            val cooldownElapsed = clockMs() - lastStartFailureMs >= startRetryCooldownMs
            val blockedByError = status.value.error != null && !retryOnError && !cooldownElapsed
            if (monitor?.isActive != true && !blockedByError) {
                status.value = TailnetStatus(state = "Starting")
                monitor = scope.launch(ioDispatcher) {
                    val failure = try {
                        backend.start(stateDir.path, "helix-android")
                        null
                    } catch (e: Exception) {
                        IOException("Could not start the embedded Tailscale node.", e)
                    } catch (e: LinkageError) {
                        IOException("This device could not load the embedded Tailscale node.", e)
                    }
                    if (failure == null) {
                        monitorNode()
                    } else {
                        lastStartFailureMs = clockMs()
                        status.value = TailnetStatus(error = failure)
                    }
                }
            }
        }
    }

    private suspend fun requireStreamReady() {
        if (host.isBlank()) throw IOException(TAILNET_UNAVAILABLE)
        ensureStarted(retryOnError = true)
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

    override fun awaitHomeForwardPort(timeoutMs: Long): HomeForwardResolution {
        if (!hasHomeHost) return HomeForwardResolution.Unavailable(TAILNET_UNAVAILABLE)
        val effectiveTimeoutMs = timeoutMs.coerceAtLeast(0L)
        val initial = status.value
        if (initial.state == "Stopped") {
            ensureStarted(retryOnError = false)
        }
        val readyState = resolveHomeNodeState(effectiveTimeoutMs)
        return when {
            readyState == null -> HomeForwardResolution.Unavailable(STARTING_TIMEOUT_MESSAGE)
            readyState.state == "Running" -> homeReachability.awaitReady()
            readyState.state == "NeedsLogin" || readyState.loginUrl.isNotBlank() ->
                HomeForwardResolution.Unavailable(NEEDS_LOGIN_MESSAGE)
            readyState.error != null ->
                HomeForwardResolution.Unavailable(readyState.error.message ?: NODE_ERROR_MESSAGE)
            else -> HomeForwardResolution.Unavailable(STARTING_TIMEOUT_MESSAGE)
        }
    }

    private fun resolveHomeNodeState(timeoutMs: Long): TailnetStatus? {
        val current = status.value
        val terminal = current.state == "Running" ||
            current.state == "NeedsLogin" ||
            current.loginUrl.isNotBlank() ||
            current.error != null
        return when {
            terminal -> current
            timeoutMs == 0L -> null
            else -> try {
                runBlocking {
                    withTimeoutOrNull(timeoutMs) {
                        state.first {
                            it.state == "Running" ||
                                it.state == "NeedsLogin" ||
                                it.loginUrl.isNotBlank() ||
                                it.error != null
                        }
                    }
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Interrupted while waiting for Tailscale.").apply { initCause(e) }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught") // Gomobile maps Go errors to Exception.
    private fun openOrReuseHomeForward(): HomeForwardResolution = synchronized(homeForwardLock) {
        homeForwardPort?.let { return HomeForwardResolution.Ready(it) }
        try {
            val port = backend.forward("tcp", 0, homeHost, homePort)
            homeForwardPort = port
            HomeForwardResolution.Ready(port)
        } catch (e: Exception) {
            HomeForwardResolution.Unavailable(
                "Could not open the Tailscale relay to the home host: ${e.message ?: e.javaClass.simpleName}",
            )
        }
    }

    override fun onNetworkChanged() {
        runCatching { backend.notifyNetworkChange() }
        synchronized(homeForwardLock) {
            val port = homeForwardPort
            homeForwardPort = null
            if (port != null) {
                runCatching { backend.stopForward("tcp", port) }
            }
        }
        homeReachability.reset()
    }

    override fun noteHomeRelayFailure(): String? = homeReachability.noteRelayFailure()

    private suspend fun monitorNode() {
        try {
            while (true) {
                val current = backend.state()
                val login = if (current == "NeedsLogin") backend.loginUrl() else ""
                val previous = status.value.state
                if (previous != current) {
                    homeReachability.reset()
                }
                status.update {
                    it.copy(
                        state = current,
                        loginUrl = login,
                        homeFailure = if (current == "Running") it.homeFailure else null,
                    )
                }
                delay(pollIntervalMs)
            }
        } finally {
            backend.stop()
            pairingReady = false
            homeReachability.reset()
            synchronized(homeForwardLock) {
                homeForwardPort = null
            }
        }
    }

    override suspend fun prepareStream() {
        requireStreamReady()
        streamLock.withLock {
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
        if (host.isBlank()) throw IOException(TAILNET_UNAVAILABLE)
        try {
            backend.forward(protocol, port, host, port)
        } catch (e: Exception) {
            throw IOException("Could not bind the Tailscale $protocol relay on port $port.", e)
        }
    }

    override fun closeStreamForward(protocol: String, port: Int) {
        backend.stopForward(protocol, port)
    }

    companion object {
        const val DEFAULT_HOME_PORT = 443
        const val POLL_INTERVAL_MS = 1_000L
        const val START_TIMEOUT_MS = 12_000L
        const val HOME_WAIT_TIMEOUT_MS = 3_500L
        const val HOME_CHECK_TIMEOUT_MS = 5_000L
        const val HOME_RECHECK_COOLDOWN_MS = 30_000L
        const val NEEDS_LOGIN_MESSAGE = "Sign in to Tailscale to access monitoring off-LAN."
        const val STARTING_TIMEOUT_MESSAGE = "Tailscale is still starting. Retry shortly to load off-LAN monitoring."
        const val NODE_ERROR_MESSAGE = "Embedded Tailscale node is unavailable."
        const val START_RETRY_COOLDOWN_MS = 30_000L
        private const val NANOS_PER_MS = 1_000_000L
    }
}
