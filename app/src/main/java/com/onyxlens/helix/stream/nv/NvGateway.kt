package com.onyxlens.helix.stream.nv

import com.onyxlens.helix.core.model.AppDiscovery
import com.onyxlens.helix.core.model.HostApp
import com.onyxlens.helix.core.model.HostAppCatalog
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.VirtualDisplayStatus
import java.io.IOException
import java.security.SecureRandom

/** Everything the native stream session needs from a successful /launch or /resume. */
class NvLaunch(
    val host: String,
    val rtspSessionUrl: String,
    val appVersion: String,
    val gfeVersion: String,
    val serverCodecModeSupport: Int,
    val riKey: ByteArray,
    val riKeyId: Int,
    val appTitle: String,
    val resumed: Boolean,
)

sealed class PairingCheck {
    object Paired : PairingCheck()
    object NotPaired : PairingCheck()
}

/** Host-facing operations the stream client drives; faked in unit tests. */
interface NvGateway {
    /** Reads serverinfo and reports whether this client is paired with the host. Throws [java.io.IOException]. */
    suspend fun checkPairing(host: String): PairingCheck

    /** Runs the full PIN pairing; suspends until the owner types [pin] on the host (cancellable). */
    suspend fun pair(host: String, pin: String): PairResult

    /**
     * applist -> app pick -> /launch, /resume or /cancel + /launch (see [DefaultNvGateway.launch]).
     * Requires a paired host. Throws before the native session starts when the host refuses.
     */
    suspend fun launch(host: String, config: StreamConfig, launchQueryParams: String): NvLaunch

    /**
     * Lists the host's apps and virtual-display readiness. [AppDiscovery.Unpaired] (no request sent) when this
     * client has no pairing with [host]. Throws [java.io.IOException] when the host cannot be read.
     */
    suspend fun discoverApps(host: String): AppDiscovery =
        AppDiscovery.Unavailable("App discovery not supported")

    /** Asks [host] to remove this client from its pairing list. */
    suspend fun unpair(host: String)

    /** Reads plain-text clipboard from the paired host over GameStream mTLS (`47984/actions/clipboard`). */
    suspend fun getClipboard(host: String): String =
        throw UnsupportedOperationException("Clipboard not supported")

    /** Sets plain-text clipboard on the paired host over GameStream mTLS (`47984/actions/clipboard`). */
    suspend fun setClipboard(host: String, text: String): Unit =
        throw UnsupportedOperationException("Clipboard not supported")
}

/** Somebody closed the app, here or on the PC, so a stream that comes back by itself does not open it again. */
private fun StreamConfig.checkThatItStillRuns(info: NvServerInfo) {
    if (resumeOnly && info.currentGame == 0) throw NvNothingRunsException()
}

/**
 * HTTPS failed: a network that is not steady, a host that restarts, or a changed certificate. The host then answered
 * over HTTP, where it says "not paired" to everybody, so nobody knows whether this device still is.
 */
internal class NvPairingUnknownException : IOException(
    "The PC did not accept the pairing. If this device was removed there, forget the pairing in Stream settings.",
)

/** The host answered over HTTPS that this device is no longer paired. Pairing it again is the fix. */
internal class NvNotPairedException : IOException("Host no longer lists this client as paired")

/** What a host says to a device that it knows. Throws when it does not know this one, or when that is not certain. */
private suspend fun NvHostApi.pairedServerInfo(): NvServerInfo {
    val info = getServerInfo()
    if (info.isPaired) return info
    throw if (lastServerInfoViaHttps) {
        NvNotPairedException()
    } else {
        NvPairingUnknownException()
    }
}

class DefaultNvGateway(
    private val identityStore: NvIdentityStore,
    private val random: SecureRandom = SecureRandom(),
    /** Test seam for the host calls behind discovery and launch; defaults to the mTLS [NvHttp]. */
    private val hostApiFactory: (suspend (String) -> NvHostApi)? = null,
    /** Loopback route for a remote host. Pairing remains keyed by the selected host. */
    private val connectHost: String? = null,
) : NvGateway {

    private suspend fun hostApi(host: String): NvHostApi = hostApiFactory?.invoke(host) ?: newHttp(host)

    private suspend fun newHttp(host: String): NvHttp {
        val identity = identityStore.loadOrCreateIdentity()
        return NvHttp(
            host = connectHost ?: host,
            uniqueId = identityStore.uniqueId(),
            identity = identity,
            serverCert = identityStore.pinnedServerCert(host),
        )
    }

    override suspend fun checkPairing(host: String): PairingCheck {
        val http = newHttp(host)
        val pinned = http.serverCert
        val info = http.getServerInfo()
        if (pinned != null && info.isPaired) return PairingCheck.Paired
        if (pinned != null) {
            if (!http.lastServerInfoViaHttps) {
                // Keep the pin and let the caller try again.
                throw NvPairingUnknownException()
            }
            // The host answered over HTTPS but no longer lists us (unpaired there): drop the stale pin.
            identityStore.clearPairing(host)
        }
        return PairingCheck.NotPaired
    }

    override suspend fun pair(host: String, pin: String): PairResult {
        val http = newHttp(host)
        // Pair over plain HTTP regardless of any stale pin.
        http.serverCert = null
        val info = http.getServerInfo()
        val result = PairingManager(identityStore.loadOrCreateIdentity()).pair(info.majorVersion, pin, http)
        if (result is PairResult.Paired) identityStore.savePinnedServerCert(host, result.serverCert)
        return result
    }

    override suspend fun discoverApps(host: String): AppDiscovery {
        val http = hostApi(host)
        if (!http.isPinned) return AppDiscovery.Unpaired
        val info = http.pairedServerInfo()
        val apps = http.getAppList().map { HostApp(it.id, it.title, it.isHdrSupported) }
        return AppDiscovery.Loaded(
            HostAppCatalog(
                apps = apps,
                currentGame = info.currentGame,
                virtualDisplay = VirtualDisplayStatus(
                    capable = info.virtualDisplayCapable,
                    driverReady = info.virtualDisplayDriverReady,
                    hdrCapable = info.virtualDisplayHdrCapable,
                ),
            ),
        )
    }

    override suspend fun launch(host: String, config: StreamConfig, launchQueryParams: String): NvLaunch {
        val http = hostApi(host)
        if (!http.isPinned) throw NvHttpException("Host is not paired")
        val info = http.pairedServerInfo()

        val apps = http.getAppList()
        if (apps.isEmpty()) throw NvHttpException("Host has no apps to stream")
        val app = pickApp(apps, config)

        if (!isConcurrentApp(app)) config.checkThatItStillRuns(info)

        val riKey = ByteArray(16).also { random.nextBytes(it) }
        val riKeyId = random.nextInt()
        val params = NvLaunchParams(
            appId = app.id,
            width = config.width,
            height = config.height,
            fps = config.fps,
            riKey = riKey,
            riKeyId = riKeyId,
            extraQuery = launchQueryParams,
        )
        val running = info.currentGame
        val resumed = running == app.id
        val response = when {
            running == 0 -> http.launch(params)
            resumed -> http.resume(params)
            // Remote Monitor / Remote Input run beside the active app on their own virtual session.
            isConcurrentApp(app) -> http.launch(params)
            config.replaceRunningApp -> {
                if (!http.cancel()) throw NvHttpException("Host did not stop the running app")
                http.launch(params)
            }
            // The screen that shows this has its own buttons for what to do next.
            else -> throw NvHttpException("Another app is already running on the PC.")
        }
        val url = response.sessionUrl?.takeIf { it.isNotBlank() }
            ?: throw NvHttpException("Host did not return an RTSP session URL")

        return NvLaunch(
            host = connectHost ?: host,
            rtspSessionUrl = url,
            appVersion = info.appVersion,
            gfeVersion = info.gfeVersion,
            serverCodecModeSupport = info.serverCodecModeSupport,
            riKey = riKey,
            riKeyId = riKeyId,
            appTitle = app.title,
            resumed = resumed,
        )
    }

    private fun pickApp(apps: List<NvApp>, config: StreamConfig): NvApp {
        val id = config.appId
        if (id != null) {
            return apps.firstOrNull { it.id == id }
                ?: throw NvHttpException("${config.appTitle} is not on the PC any more.")
        }
        return apps.firstOrNull { it.title.equals(config.appTitle, ignoreCase = true) }
            ?: apps.firstOrNull { it.title.equals(StreamConfig.DEFAULT_APP_TITLE, ignoreCase = true) }
            ?: apps.first()
    }

    private fun isConcurrentApp(app: NvApp) = CONCURRENT_APP_TITLES.any { it.equals(app.title, ignoreCase = true) }

    companion object {
        /** Vibepollo virtual-session apps that can run while another app is active. */
        val CONCURRENT_APP_TITLES = setOf("Remote Monitor", "Remote Input")
    }

    override suspend fun unpair(host: String) = newHttp(host).unpair()

    override suspend fun getClipboard(host: String): String {
        val http = newHttp(host)
        if (http.serverCert == null) throw NvHttpException("Host is not paired")
        return http.getClipboardText()
    }

    override suspend fun setClipboard(host: String, text: String) {
        val http = newHttp(host)
        if (http.serverCert == null) throw NvHttpException("Host is not paired")
        http.setClipboardText(text)
    }
}
