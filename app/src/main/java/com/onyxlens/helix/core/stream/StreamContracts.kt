package com.onyxlens.helix.core.stream

import android.view.Surface
import com.onyxlens.helix.core.model.AppDiscovery
import com.onyxlens.helix.core.model.ClipboardSource
import com.onyxlens.helix.core.model.ClipboardSyncState
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.core.model.StreamTelemetry
import kotlinx.coroutines.flow.StateFlow

/** Whether, and over which way, a PC can be reached from where the device is now. */
interface StreamReach {
    /**
     * Tells the client how to find out whether the device is at home. At home a PC that does not answer is off, so
     * Tailscale is not tried for it. The client asks again for every route, because the device moves.
     */
    fun setAtHomeCheck(atHome: suspend () -> Boolean) {}

    /** Why Tailscale cannot reach [hostIp], or null when it can. The direct way may be open all the same. */
    fun awayRefusal(hostIp: String): String? = null
}

/**
 * High-level Moonlight / Sunshine streaming client contract for Helix.
 *
 * Supports dual-path operation:
 * - Direct UDP streaming via native bridge (`DIRECT_UDP` on LAN / VPN, `<host>:47989`)
 * - Embedded Tailscale (`TAILNET`, using the same native engine)
 */
interface MoonlightStreamClient : StreamReach {
    val state: StateFlow<StreamConnectionState>
    val telemetry: StateFlow<StreamTelemetry>

    suspend fun connect(config: StreamConfig = StreamConfig())

    suspend fun disconnect()

    fun attachSurface(surface: Surface)

    fun detachSurface()

    /**
     * Detaches [surface] only if it is the currently rendering one. The stream is shared across windows,
     * so a window that is not current closing must not stop or blank the stream.
     */
    fun detachSurface(surface: Surface) = detachSurface()

    /** Cancels a pairing that is waiting for the PIN to be entered on the host. No-op otherwise. */
    fun cancelPairing() {}

    /** Forgets the stored pairing with [config]'s host (the next Start Stream pairs again). */
    suspend fun forgetPairing(config: StreamConfig) {}

    /** Lists the host's apps / virtual displays for the pre-stream picker. Throws [java.io.IOException] when unreachable. */
    suspend fun discoverApps(config: StreamConfig): AppDiscovery =
        AppDiscovery.Unavailable("App discovery is not supported by this client")

    suspend fun sendInput(event: StreamInputEvent)

    suspend fun updateConfig(config: StreamConfig)
}

/**
 * Unified cross-device clipboard bridge synchronizing text between Android local clipboard,
 * Termix SSH terminal sessions (via bracketed paste), and remote host clipboard (stream host).
 */
interface ClipboardBridge {
    val state: StateFlow<ClipboardSyncState>

    fun setAutoSync(enabled: Boolean)

    suspend fun pullFromRemote(): Result<String>

    suspend fun pushToRemote(text: String): Result<Unit>

    suspend fun pushLocalClipboard(): Result<Unit> = Result.success(Unit)

    suspend fun pasteToActiveTerminal(text: String): Result<Unit>

    suspend fun onLocalClipboardChanged(text: String, source: ClipboardSource): Result<Unit>
}
