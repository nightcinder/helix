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

/** What came of asking a PC whether it takes a stream. */
sealed interface PcAnswer {
    /** It takes streams, or the way to it needs the user, because a start then says what to do. */
    data object Ready : PcAnswer

    /** There is a way to it, and nothing answers. */
    data object Silent : PcAnswer

    /**
     * It could not be asked: the device is away, and Tailscale is not ready or ends at another PC. So nobody here can
     * tell whether the PC is on. That can change, when Tailscale is up or a VPN opens the direct way. [reason] is
     * written for the screen.
     */
    data class NoWay(val reason: String) : PcAnswer
}

/** Whether, and over which way, a PC can be reached from where the device is now. */
interface StreamReach {
    /**
     * Tells the client how to find out whether the device is at home. At home a PC that does not answer is off, so
     * Tailscale is not tried for it. The client asks again for every route, because the device moves.
     */
    fun setAtHomeCheck(atHome: suspend () -> Boolean) {}

    /** Asks once whether a stream can start now. Never starts anything. */
    suspend fun ask(config: StreamConfig): PcAnswer = PcAnswer.Ready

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

    /** Holds the choices of the Stream page as some window made them last; null before the first one. */
    val choices: StateFlow<StreamConfig?>

    /** Tells every window what one chose. [updateConfig] brings it to a stream that runs. */
    fun choose(config: StreamConfig)

    suspend fun connect(config: StreamConfig = StreamConfig())

    /**
     * Starts [config] only while no other stream is under way, and says whether it did. For a start that nobody presses
     * a button for at that moment: it must not take the place of one that somebody just asked for.
     */
    suspend fun connectIfFree(config: StreamConfig): Boolean {
        if (state.value.status.isUnderWay) return false
        connect(config)
        return true
    }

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

    /**
     * A stream that runs from the same PC starts again with the choices in [config],
     * with the app it has. One from another PC is left alone.
     */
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
