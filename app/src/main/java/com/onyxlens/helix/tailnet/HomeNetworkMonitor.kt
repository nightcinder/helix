package com.onyxlens.helix.tailnet

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import com.onyxlens.helix.ui.panels.NetworkLocation
import com.onyxlens.helix.ui.panels.NetworkLocationClassifier
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

internal enum class NetworkChangeKind {
    AVAILABLE,
    LOST,
    CAPABILITIES_CHANGED,
    LINK_PROPERTIES_CHANGED,
}

internal data class NetworkChangeEvent(
    val kind: NetworkChangeKind,
    val detail: String = "",
)

/**
 * Process-scoped coordinator for LAN/WAN detection, embedded tsnet startup off-LAN, connection-pool
 * eviction, and terminal reconnection on OS network transitions (Wi-Fi <-> cellular, VPN up/down).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class HomeNetworkMonitor(
    private val classifierProvider: () -> NetworkLocationClassifier,
    private val networkChanges: Flow<NetworkChangeEvent>,
    private val tailnet: HomeTailnetAccess,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val onEvictConnections: () -> Unit = {},
    private val onReconnectTerminals: () -> Unit = {},
    private val onTailnetReadyOffLan: suspend () -> Unit = {},
) {
    private val started = AtomicBoolean(false)
    private val evalMutex = Mutex()
    private val initialLocation = CompletableDeferred<NetworkLocation>()

    private val _location = MutableStateFlow(NetworkLocation.CHECKING)
    val location: StateFlow<NetworkLocation> = _location.asStateFlow()

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch(ioDispatcher) {
            evaluate(isNetworkChange = false)
        }
        scope.launch(ioDispatcher) {
            networkChanges.collectLatest {
                if (debounceMs > 0L) delay(debounceMs)
                evaluate(isNetworkChange = true)
            }
        }
        scope.launch(ioDispatcher) {
            observeTailnetReady()
        }
    }

    /** Triggers an immediate re-evaluation (for example when returning to the foreground). */
    fun refreshNow() {
        start()
        scope.launch(ioDispatcher) {
            evaluate(isNetworkChange = false)
        }
    }

    /**
     * Waits briefly for the initial LAN/WAN check when a network call races cold start, so the first
     * off-LAN call uses the real location instead of guessing.
     */
    fun awaitInitialLocationBlocking(timeoutMs: Long = INITIAL_CHECK_TIMEOUT_MS): NetworkLocation {
        start()
        val current = _location.value
        if (current != NetworkLocation.CHECKING) return current
        return runCatching {
            runBlocking {
                withTimeoutOrNull(timeoutMs) { initialLocation.await() }
            }
        }.getOrNull() ?: NetworkLocation.WAN
    }

    private suspend fun evaluate(isNetworkChange: Boolean) = evalMutex.withLock {
        val previous = _location.value
        val current = classifierProvider().check()
        _location.value = current
        initialLocation.complete(current)

        val locationChanged = previous != NetworkLocation.CHECKING && previous != current
        val routeRefreshNeeded = isNetworkChange || locationChanged

        if (routeRefreshNeeded) {
            tailnet.onNetworkChanged()
            onEvictConnections()
        }
        if (current == NetworkLocation.WAN && tailnet.hasHomeHost) {
            tailnet.ensureStarted(retryOnError = routeRefreshNeeded)
        }
        if (routeRefreshNeeded) {
            onReconnectTerminals()
        }
    }

    private suspend fun observeTailnetReady() {
        var previousState = tailnet.state.value.state
        tailnet.state
            .map { it.state }
            .distinctUntilChanged()
            .collect { currentState ->
                val becameRunning = currentState == "Running" && previousState != "Running"
                val hadNonStoppedPrior = previousState != "Stopped"
                previousState = currentState
                if (becameRunning && tailnet.hasHomeHost && _location.value == NetworkLocation.WAN) {
                    tailnet.awaitHomeForwardPort()
                    onEvictConnections()
                    if (hadNonStoppedPrior) {
                        onReconnectTerminals()
                    }
                    runCatching { onTailnetReadyOffLan() }
                }
            }
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 250L
        const val INITIAL_CHECK_TIMEOUT_MS = 2_000L
    }
}

/**
 * Tracks default-network changes via [ConnectivityManager.registerDefaultNetworkCallback].
 * Filters out noisy capability updates (such as RSSI ticks) and emits only when the active network,
 * transport bitmask (Wi-Fi/cellular/Ethernet/VPN), or DNS servers change.
 */
internal object AndroidNetworkChangeSource {

    private data class NetworkFingerprint(
        val handle: Long,
        val transports: Int,
        val dnsServers: List<String>,
    )

    fun changes(context: Context): Flow<NetworkChangeEvent> = callbackFlow {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (cm == null) {
            awaitClose {}
            return@callbackFlow
        }
        val stateLock = Any()
        // Seed from the network active now, before the callback registers. Null means offline. Seeding
        // from the first callback instead swallowed the first real change after an offline start,
        // because that callback only stored the state.
        var lastFingerprint: NetworkFingerprint? = cm.activeNetwork?.let { fingerprintOf(cm, it) }

        fun updateFingerprint(
            network: Network,
            caps: NetworkCapabilities? = null,
            lp: LinkProperties? = null,
        ): Boolean = synchronized(stateLock) {
            val next = fingerprintOf(cm, network, caps, lp)
            if (next == lastFingerprint) return@synchronized false
            lastFingerprint = next
            true
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (updateFingerprint(network)) {
                    trySend(NetworkChangeEvent(NetworkChangeKind.AVAILABLE))
                }
            }

            override fun onLost(network: Network) {
                val shouldEmit = synchronized(stateLock) {
                    val changed = lastFingerprint?.handle == network.networkHandle
                    if (changed) lastFingerprint = null
                    changed
                }
                if (shouldEmit) {
                    trySend(NetworkChangeEvent(NetworkChangeKind.LOST))
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                if (updateFingerprint(network, caps = networkCapabilities)) {
                    trySend(NetworkChangeEvent(NetworkChangeKind.CAPABILITIES_CHANGED))
                }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (updateFingerprint(network, lp = linkProperties)) {
                    trySend(NetworkChangeEvent(NetworkChangeKind.LINK_PROPERTIES_CHANGED))
                }
            }
        }

        val registered = runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
        awaitClose {
            if (registered) {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }
    }

    /** Resolves [hostname] against the current active [Network] when available so DNS follows switches immediately. */
    fun activeNetworkResolver(context: Context): (String) -> List<String> {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return { hostname ->
            val active = cm?.activeNetwork
            val resolved = if (active != null) {
                active.getAllByName(hostname)
            } else {
                InetAddress.getAllByName(hostname)
            }
            resolved.mapNotNull { it.hostAddress }
        }
    }

    private const val BIT_WIFI = 1 shl 0
    private const val BIT_CELLULAR = 1 shl 1
    private const val BIT_ETHERNET = 1 shl 2
    private const val BIT_VPN = 1 shl 3

    private fun fingerprintOf(
        cm: ConnectivityManager,
        network: Network,
        caps: NetworkCapabilities? = null,
        lp: LinkProperties? = null,
    ): NetworkFingerprint {
        val resolvedCaps = caps ?: runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
        val resolvedLp = lp ?: runCatching { cm.getLinkProperties(network) }.getOrNull()
        return NetworkFingerprint(
            handle = network.networkHandle,
            transports = transportMask(resolvedCaps),
            dnsServers = resolvedLp?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty().sorted(),
        )
    }

    private fun transportMask(caps: NetworkCapabilities?): Int {
        if (caps == null) return 0
        var mask = 0
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) mask = mask or BIT_WIFI
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) mask = mask or BIT_CELLULAR
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) mask = mask or BIT_ETHERNET
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) mask = mask or BIT_VPN
        return mask
    }
}
