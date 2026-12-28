package com.onyxlens.helix.stream

import com.onyxlens.helix.core.model.MAX_RECONNECTS
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamTransportMode

/** When a stream that broke off is started again, and how often. */
internal object StreamReconnects {
    /** The first wait; every later one is that much longer. A Wi-Fi that changes its access point needs seconds. */
    const val PAUSE_MS = 2_000L

    /** A try that hangs counts as a failed one after this time. */
    const val TRY_LIMIT_MS = 30_000L

    /**
     * The engine reports "connected" before the first picture. Only a stream that ran this long has really come back;
     * without this a stream that always breaks off after a moment would be started for ever.
     */
    const val STABLE_MS = 60_000L

    /** Moonlight's own codes for a stream that would break off again: see the ML_ERROR values in Limelight.h. */
    private const val ENDED_RIGHT_AFTER_THE_START = -102
    private const val PROTECTED_CONTENT = -103
    private const val FRAME_CONVERSION = -104
    private val WOULD_END_AGAIN = setOf(ENDED_RIGHT_AFTER_THE_START, PROTECTED_CONTENT, FRAME_CONVERSION)

    /** The other failures need the user, so another try would only ask for the same thing again. */
    private val WORTH_ANOTHER_TRY = setOf(
        StreamFailure.LOST,
        StreamFailure.NO_ANSWER,
        StreamFailure.NOT_READY,
        // The way to the PC changed; the next try over HTTPS can prove the pairing again.
        StreamFailure.PAIRING_UNKNOWN,
        StreamFailure.ENGINE,
        StreamFailure.TAILSCALE,
        // Without Wi-Fi the device cannot tell that it is at home, so for a moment it looks like being away.
        StreamFailure.AWAY_FROM_HOME,
    )

    /** Without Wi-Fi at home the way leads through Tailscale for a moment, and that asks for a sign-in at once. */
    private const val SIGN_IN_TRIES = 3

    fun canComeBack(errorCode: Int): Boolean = errorCode !in WOULD_END_AGAIN

    /** [tries] have failed, the last one with [end]. */
    fun isWorthAnotherTry(end: StreamEnd, tries: Int, mode: StreamTransportMode): Boolean = when {
        tries >= MAX_RECONNECTS -> false
        end.failure == StreamFailure.TAILSCALE_SIGN_IN -> mode == StreamTransportMode.AUTO && tries < SIGN_IN_TRIES
        else -> end.failure in WORTH_ANOTHER_TRY
    }
}

/** The stream broke off, and nobody ended it. */
internal fun StreamSession.droppedFor(end: StreamEnd) = copy(
    engine = StreamSession.NO_ENGINE,
    lastEnd = end,
    shown = shown.settled(StreamConnectionStatus.Reconnecting).copy(reconnectTry = tries + 1),
)

/** Plans the next try, or gives up when none is left or a failure needs the user. */
internal fun StreamSession.nextTry(): StreamSession {
    val end = lastEnd ?: return this
    val goesOn = StreamReconnects.isWorthAnotherTry(end, tries, next.transportMode)
    return if (goesOn) copy(tries = tries + 1, shown = shown.copy(reconnectTry = tries + 1)) else endedFor(end)
}

/**
 * The wait before a try is over. The try takes back what runs on the PC and nothing else: whoever ended the app there,
 * or opened another one, wanted that.
 */
internal fun StreamSession.tryBegins(): StreamSession = if (!isBetweenTries) this else copy(
    lastEnd = null,
    shown = shown.copy(session = next.copy(replaceRunningApp = false, resumeOnly = true)),
)

/** A picture that came in the last moment counts, so this only ends a try that is still under way. */
internal fun StreamSession.tryRanOut(): StreamSession =
    if (isStarting) failed(StreamEnd(StreamFailure.NO_ANSWER, "The host did not answer in time")) else this

/** The stream has run long enough to say that it is back. */
internal fun StreamSession.ranWell(): StreamSession = if (isRunning) copy(tries = 0) else this

/** A session that is under way keeps its settings; one that is brought back uses these from the next try on. */
internal fun StreamSession.settingsChanged(config: StreamConfig): StreamSession =
    if (isStarting || isRunning || isBetweenTries) copy(next = config) else this
