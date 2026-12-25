package com.onyxlens.helix.stream

import com.onyxlens.helix.core.model.MAX_RECONNECTS
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamTransportMode

/** Why a start or a stream did not go on. [message] is written for the screen. */
internal data class StreamEnd(
    val failure: StreamFailure,
    val message: String,
    val loginUrl: String? = null,
)

/**
 * All that is known about the one stream session, and the only place that decides what an event changes. There is one
 * function per event; those about bringing a stream back are in StreamReconnects.kt. An event that comes late, twice
 * or in a state it does not belong to changes nothing.
 */
internal data class StreamSession(
    /** What the screens see. */
    val shown: StreamConnectionState = StreamConnectionState(),
    /** The settings for the next try to bring the stream back; [shown] has those that are in use. */
    val next: StreamConfig = StreamConfig(),
    /** The run of the native engine whose reports count, or [NO_ENGINE]. */
    val engine: Int = NO_ENGINE,
    /** The tries to bring the stream back since it last ran well. */
    val tries: Int = 0,
    /** Only while the stream is being brought back: how the last try ended. Null while a try is under way. */
    val lastEnd: StreamEnd? = null,
) {
    private val status get() = shown.status

    /** A start that the user asked for is under way. */
    private val isFirstStart
        get() = status == StreamConnectionStatus.Connecting || status == StreamConnectionStatus.Pairing

    /** A try to bring the stream back is under way. */
    private val isTry get() = status == StreamConnectionStatus.Reconnecting && lastEnd == null

    /** The stream broke off or a try failed, and nothing is under way at this moment. */
    val isBetweenTries: Boolean get() = status == StreamConnectionStatus.Reconnecting && lastEnd != null

    val isStarting: Boolean get() = isFirstStart || isTry

    val isRunning: Boolean get() = status == StreamConnectionStatus.Connected

    fun routeChosen(mode: StreamTransportMode): StreamSession =
        if (isStarting) copy(shown = shown.copy(activeTransport = mode)) else this

    /** Only the first start tells its steps: the screen for a dropped stream counts the tries instead. */
    fun stage(name: String): StreamSession =
        if (status == StreamConnectionStatus.Connecting) copy(shown = shown.copy(stage = name)) else this

    fun pairingAsked(pin: String): StreamSession = when {
        status == StreamConnectionStatus.Connecting ->
            copy(shown = shown.copy(status = StreamConnectionStatus.Pairing, pairingPin = pin, stage = null))
        // Nobody asked for a PIN here: the stream only wanted to come back.
        isTry -> failed(StreamEnd(StreamFailure.NOT_PAIRED, "The host no longer knows this device"))
        else -> this
    }

    fun paired(): StreamSession = if (status != StreamConnectionStatus.Pairing) this else copy(
        shown = shown.copy(status = StreamConnectionStatus.Connecting, pairingPin = null, stage = "Paired"),
    )

    fun pairingCancelled(): StreamSession = if (status != StreamConnectionStatus.Pairing) this else copy(
        shown = shown.copy(status = StreamConnectionStatus.NotPaired, pairingPin = null),
    )

    fun engineBegins(run: Int): StreamSession = if (isStarting) copy(engine = run) else this

    /** [event] was reported by this [run] of the engine. It is old news when that run does not count any more. */
    fun fromEngine(run: Int, event: StreamSession.() -> StreamSession): StreamSession =
        if (run == engine) event() else this

    fun connected(epochMs: Long): StreamSession = if (!isStarting) this else copy(
        lastEnd = null,
        shown = shown.copy(
            status = StreamConnectionStatus.Connected,
            connectedEpochMs = epochMs,
            stage = null,
            reconnectTry = 0,
        ),
    )

    /** A stream that ran and broke off comes back, a start that fails is over, and a try is followed by the next. */
    fun failed(end: StreamEnd, canComeBack: Boolean = false): StreamSession = when {
        isTry -> copy(engine = NO_ENGINE, lastEnd = end)
        isRunning && canComeBack && tries < MAX_RECONNECTS -> droppedFor(end)
        isRunning || isFirstStart -> endedFor(end)
        else -> this
    }

    /** The app was closed on the PC, or the PC ended the stream. Nobody here asked for it, and it is no error. */
    fun endedByHost(): StreamSession = if (!isRunning && !isStarting) this else copy(
        engine = NO_ENGINE,
        lastEnd = null,
        shown = shown.settled(StreamConnectionStatus.Disconnected)
            .copy(activeTransport = StreamTransportMode.AUTO, errorMessage = "The host ended the stream"),
    )

    companion object {
        const val NO_ENGINE = 0

        /** The user asked for a start, and there is no session left from before. */
        fun starting(config: StreamConfig) = StreamSession(
            shown = StreamConnectionState(
                status = StreamConnectionStatus.Connecting,
                targetHostIp = config.hostIp,
                stage = "Checking network",
                session = config,
            ),
            next = config,
        )
    }
}

/** The PC opened this app. It is the first one in the list when the picked one had no id and is not there. */
internal fun StreamSession.launched(appTitle: String): StreamSession = if (!isStarting) this else copy(
    shown = shown.copy(session = shown.session?.copy(appTitle = appTitle)),
    next = next.copy(appTitle = appTitle),
)

/** The user ended whatever there was. */
internal fun StreamSession.disconnected() = StreamSession(
    shown = shown.settled(StreamConnectionStatus.Disconnected)
        .copy(activeTransport = StreamTransportMode.AUTO, session = null),
)

internal fun StreamSession.forgotten(): StreamSession =
    disconnected().run { copy(shown = shown.copy(status = StreamConnectionStatus.NotPaired)) }

/** The session is over, and [end] is the error on the screen. */
internal fun StreamSession.endedFor(end: StreamEnd) = copy(
    engine = StreamSession.NO_ENGINE,
    lastEnd = null,
    shown = shown.settled(StreamConnectionStatus.Error)
        .copy(errorMessage = end.message, failure = end.failure, loginUrl = end.loginUrl),
)

/** Takes away what is only true while a session lives. */
internal fun StreamConnectionState.settled(status: StreamConnectionStatus) = copy(
    status = status,
    errorMessage = null,
    failure = null,
    loginUrl = null,
    connectedEpochMs = null,
    pairingPin = null,
    stage = null,
    reconnectTry = 0,
)
