package com.onyxlens.helix.core.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

@Serializable(with = StreamTransportModeSerializer::class)
enum class StreamTransportMode(val displayName: String) {
    AUTO("Auto (Direct / Tailscale)"),
    DIRECT_UDP("Direct UDP (LAN / WireGuard)"),
    TAILNET("Tailscale");

    val inApp: Boolean get() = this == DIRECT_UDP || this == TAILNET
}

internal object StreamTransportModeSerializer : KSerializer<StreamTransportMode> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("StreamTransportMode", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: StreamTransportMode) {
        encoder.encodeString(value.name)
    }

    override fun deserialize(decoder: Decoder): StreamTransportMode {
        val raw = decoder.decodeString()
        return StreamTransportMode.entries.firstOrNull { it.name == raw } ?: StreamTransportMode.AUTO
    }
}

@Serializable
enum class StreamCodec(val mimeType: String, val wireName: String) {
    HEVC("video/hevc", "HEVC"),
    AV1("video/av01", "AV1"),
    H264("video/avc", "H264"),
}

@Serializable
enum class StreamResolution(
    val width: Int,
    val height: Int,
    val label: String,
    val recommendedBitrateKbps: Int = 20000,
) {
    WUXGA_1200P(1920, 1200, "1200p (16:10)", 20000),
    WQXGA_1600P(2560, 1600, "1600p (16:10)", 30000),
    ULTRAWIDE_1200P(2560, 1200, "2560x1200 (21:10)", 30000),
    UWQHD_1440P(3440, 1440, "3440x1440 (21:9)", 40000),
    SUPER_ULTRAWIDE_1200P(3840, 1200, "3840x1200 (32:10)", 40000),
    HD_1080P(1920, 1080, "1080p (16:9)", 20000),
    QHD_1440P(2560, 1440, "1440p (16:9)", 30000),
    UHD_4K(3840, 2160, "4K (16:9)", 50000);

    val aspectRatio: Float
        get() = width.toFloat() / height.toFloat()

    fun spatialPanelWidthDp(
        videoHeightDp: Int = 520,
        chromeHorizontalDp: Int = 24,
        minWidthDp: Int = 900,
        maxWidthDp: Int = 1680,
    ): Int = ((videoHeightDp * aspectRatio).toInt() + chromeHorizontalDp).coerceIn(minWidthDp, maxWidthDp)

    fun spatialWingOffsetXDp(
        centerWidthDp: Int = spatialPanelWidthDp(),
        wingWidthDp: Int = 640,
        gapDp: Int = 40,
    ): Int = (centerWidthDp / 2) + (wingWidthDp / 2) + gapDp
}

@Immutable
@Serializable
data class StreamConfig(
    val hostIp: String = DEFAULT_HOST_IP,
    /** What the PC was called when it was picked. A window that opens later has no other name for it. */
    val hostName: String? = null,
    val port: Int = DEFAULT_PORT,
    val fps: Int = DEFAULT_FPS,
    val bitrateKbps: Int = DEFAULT_BITRATE_KBPS,
    val codec: StreamCodec = StreamCodec.HEVC,
    val resolution: StreamResolution = StreamResolution.WUXGA_1200P,
    val transportMode: StreamTransportMode = StreamTransportMode.AUTO,
    /** Host app id picked from `/applist`; null means "resolve [appTitle] on the host". */
    val appId: Int? = null,
    val appTitle: String = DEFAULT_APP_TITLE,
    /** When another app is running on the host: stop it (`/cancel`) before launching [appId]. */
    val replaceRunningApp: Boolean = false,
    /**
     * For a stream that comes back by itself: only take back what still runs on the host. Nothing is launched but the
     * virtual displays, which the host never lists as running.
     */
    val resumeOnly: Boolean = false,
    /** The number of the start this belongs to, see [com.onyxlens.helix.core.stream.StreamStarts]. 0 before one. */
    val start: Long = 0,
) {
    val width: Int get() = resolution.width
    val height: Int get() = resolution.height

    companion object {
        const val DEFAULT_APP_TITLE = "Desktop"
        /** Build-time default stream host (HELIX_STREAM_HOST); blank until a Termix host is picked. */
        const val DEFAULT_HOST_IP = SiteConfig.STREAM_HOST
        const val DEFAULT_PORT = 47989
        const val DEFAULT_FPS = 60
        const val DEFAULT_BITRATE_KBPS = 20000
    }
}

/** How often a stream that broke off is started again before its error is shown. */
const val MAX_RECONNECTS = 5

@Serializable
enum class StreamConnectionStatus {
    Disconnected,
    Connecting,
    Connected,

    /** The stream broke off, and Helix starts it again by itself. */
    Reconnecting,
    Error,

    /** Native direct path: the host has no pairing for this client yet (or pairing was cancelled). */
    NotPaired,

    /** Native direct path: waiting for the owner to type [StreamConnectionState.pairingPin] on the host. */
    Pairing,
    ;

    /** From the start until the stream ends, also while it pairs or comes back. */
    val isUnderWay: Boolean get() = when (this) {
        Connecting, Pairing, Connected, Reconnecting -> true
        Disconnected, Error, NotPaired -> false
    }
}

/**
 * Why a stream did not start or stopped, recorded where it is known. Screens choose their words from this and never
 * from the error text.
 */
@Serializable
enum class StreamFailure {
    /** Nothing answered at the PC's address. */
    NO_ANSWER,

    /** The PC answered, but it did not start the app; the error text says why. */
    REFUSED,

    /** The PC answers, but it cannot stream yet; the error text is its reason. Typical just after it woke up. */
    NOT_READY,

    /** The PC does not know this device, and pairing needs somebody at the PC. */
    NOT_PAIRED,
    PIN_REJECTED,
    PAIRING_BUSY,
    PAIRING_FAILED,

    /** Away from home only one PC can be reached, and it is not this one. The error text says which. */
    AWAY_FROM_HOME,

    /** Tailscale waits for a sign-in; [StreamConnectionState.loginUrl] is the page for it. */
    TAILSCALE_SIGN_IN,

    /** Tailscale has not started; the error text says why. */
    TAILSCALE,

    /** The PC accepted the stream, but the video connection did not come up. */
    ENGINE,

    /** The stream was running and broke off. */
    LOST,
}

@Immutable
@Serializable
data class StreamConnectionState(
    val status: StreamConnectionStatus = StreamConnectionStatus.Disconnected,
    val activeTransport: StreamTransportMode = StreamTransportMode.AUTO,
    val targetHostIp: String = StreamConfig.DEFAULT_HOST_IP,
    val errorMessage: String? = null,
    val connectedEpochMs: Long? = null,
    /** 4-digit PIN to enter on the host while [status] is [StreamConnectionStatus.Pairing]. */
    val pairingPin: String? = null,
    /** Human-readable connect stage while [status] is [StreamConnectionStatus.Connecting] (native path). */
    val stage: String? = null,
    /** Which of the [MAX_RECONNECTS] tries is under way while [status] is [StreamConnectionStatus.Reconnecting]. */
    val reconnectTry: Int = 0,
    /** Set together with [errorMessage] while [status] is [StreamConnectionStatus.Error]. */
    val failure: StreamFailure? = null,
    /** Where to sign in, for [StreamFailure.TAILSCALE_SIGN_IN]. */
    val loginUrl: String? = null,
    /** What the session was started with. It stays as long as this state says something about the session. */
    val session: StreamConfig? = null,
) {
    /** The app that was asked for. The chosen one can be another by now, for example when this one left the PC. */
    val targetApp: String? get() = session?.appTitle
}

/**
 * Measured stream telemetry. All numeric fields default to zero meaning "no data yet";
 * never populate them with configured (requested) values.
 */
@Immutable
@Serializable
data class StreamTelemetry(
    val fps: Double = 0.0,
    val bitrateKbps: Int = 0,
    val rttMs: Int = 0,
    val droppedFrames: Long = 0L,
    val activeTransport: StreamTransportMode = StreamTransportMode.AUTO,
    val activeCodec: StreamCodec = StreamCodec.HEVC,
    val width: Int = 0,
    val height: Int = 0,
    val decoderTimeMs: Double? = null,
    val outputDrops: Long? = null,
    val renderedFrames: Long? = null,
    val networkMissingFrames: Long? = null,
) {
    val hasData: Boolean
        get() = fps > 0.0 || bitrateKbps > 0 || rttMs > 0
}

@Immutable
@Serializable
sealed class StreamInputEvent {
    @Serializable
    data class MouseMove(val deltaX: Short, val deltaY: Short) : StreamInputEvent()

    @Serializable
    data class MouseButton(val button: Byte, val down: Boolean) : StreamInputEvent() {
        companion object {
            const val BUTTON_LEFT: Byte = 1
            const val BUTTON_MIDDLE: Byte = 2
            const val BUTTON_RIGHT: Byte = 3
            const val BUTTON_X1: Byte = 4
            const val BUTTON_X2: Byte = 5
        }
    }

    @Serializable
    data class Scroll(val scrollAmount: Byte) : StreamInputEvent()

    /** Absolute pointer position (touch). [x]/[y] are within a [referenceWidth] x [referenceHeight] box. */
    @Serializable
    data class MousePosition(
        val x: Short,
        val y: Short,
        val referenceWidth: Short,
        val referenceHeight: Short,
    ) : StreamInputEvent()

    /** Smooth vertical scroll; 120 units equal one wheel notch (positive = up). */
    @Serializable
    data class HighResScroll(val amount: Short) : StreamInputEvent()

    /** Smooth horizontal scroll; 120 units equal one wheel notch (positive = right). */
    @Serializable
    data class HighResHScroll(val amount: Short) : StreamInputEvent()

    @Serializable
    data class Key(
        val keyCode: Short,
        val keyAction: Byte,
        val modifiers: Byte = 0,
    ) : StreamInputEvent() {
        companion object {
            const val ACTION_DOWN: Byte = 3
            const val ACTION_UP: Byte = 4
        }
    }
}

@Serializable
enum class ClipboardSource {
    ANDROID,
    SSH_TERMINAL,
    HOST_REMOTE,
}

@Immutable
@Serializable
data class ClipboardSyncState(
    val autoSyncEnabled: Boolean = true,
    val lastSyncedText: String? = null,
    val lastSyncedHash: Int = 0,
    val lastSource: ClipboardSource? = null,
    val lastSyncEpochMs: Long = 0L,
    val isSyncing: Boolean = false,
    val lastError: String? = null,
)

/** One launchable entry of the host's `/applist` (Vibepollo apps and virtual displays). */
data class HostApp(val id: Int, val title: String, val isHdrSupported: Boolean = false)

/** Virtual-display readiness advertised by the host's `/serverinfo`. */
data class VirtualDisplayStatus(
    val capable: Boolean = false,
    val driverReady: Boolean = false,
    val hdrCapable: Boolean = false,
)

/** What the host reported for a paired client: its apps and the app currently running (0 = none). */
@Immutable
data class HostAppCatalog(
    val apps: List<HostApp>,
    val currentGame: Int,
    val virtualDisplay: VirtualDisplayStatus = VirtualDisplayStatus(),
) {
    val runningApp: HostApp? get() = apps.firstOrNull { it.id == currentGame }
}

/** Result of asking a host for its apps. Failures are thrown, never turned into placeholder apps. */
@Immutable
sealed interface AppDiscovery {
    /** This client is not paired with the host, so the mTLS `/applist` was not requested. */
    data object Unpaired : AppDiscovery

    data class Loaded(val catalog: HostAppCatalog) : AppDiscovery

    data class Unavailable(val reason: String) : AppDiscovery
}
