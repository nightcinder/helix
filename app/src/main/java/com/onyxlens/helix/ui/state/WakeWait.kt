package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.WakeFailure
import com.onyxlens.helix.core.stream.WakeRefusal

/** How far a wait for a PC has got. */
internal enum class WakePhase {
    /** Termix was asked for the wake and has not answered yet. */
    SENDING,

    /** The wake is out. Nothing runs, and the PC is asked now and then whether it takes a stream. */
    WAITING,

    /** The stream client was asked for a start. What it reports may still be about the session before. */
    ASKED,

    /** The start is the session of the client. */
    STARTING,

    /** Nothing changes any more, whatever comes. */
    OVER,
}

private fun whyNot(seenUp: Boolean?): WakeFailure = when (seenUp) {
    null -> WakeFailure.UNKNOWN
    true -> WakeFailure.NOT_STREAMING
    false -> WakeFailure.DID_NOT_WAKE
}

/**
 * All that is known about one wait for a PC, and the only place that decides what comes next. There is one function
 * per event. An event that comes late, twice or in a phase it does not belong to changes nothing.
 *
 * There is one stream client for all windows, so a wait never starts anything while another session is under way: it
 * is over as soon as it sees one that it did not start.
 *
 * Cancel, another PC, a closed screen and signing out are not events here: they throw the whole wait away.
 */
internal data class WakeWait(
    val host: TermixHost,
    val phase: WakePhase = WakePhase.SENDING,
    /** The waiting time that has passed since the wake went out. */
    val seconds: Int = 0,
    /** What Termix last said about the PC; null when it did not answer. */
    val seenUp: Boolean? = false,
    /** The second in which Termix first said that the PC is on; null while it does not say so. */
    val upSince: Int? = null,
    val starts: Int = 0,
    /** The number of the last start, see [com.onyxlens.helix.core.stream.StreamStarts]. */
    val start: Long = 0,
    /** Why it did not work. Null when it did, when it was ended, or when the error of the session says it. */
    val failed: WakeState.Failed? = null,
) {
    /** What the screen shows. */
    val shown: WakeState?
        get() = when (phase) {
            WakePhase.OVER -> failed
            else -> WakeState.Waiting(host, seconds.toFloat() / WAIT_SECONDS, seenUp, starting = hasStart)
        }

    /** A start of this wait is under way, so whoever ends the wait ends that as well. */
    val hasStart: Boolean get() = phase == WakePhase.ASKED || phase == WakePhase.STARTING

    fun wakeAnswered(refusal: WakeRefusal?): WakeWait = when {
        phase != WakePhase.SENDING -> this
        refusal == null -> copy(phase = WakePhase.WAITING)
        else -> failedWith(refusal.failure, refusal.reason)
    }

    /** [session] is what the client shows at this moment. */
    fun secondPassed(session: StreamConnectionState): WakeWait {
        if (phase == WakePhase.SENDING || phase == WakePhase.OVER) return this
        val later = copy(seconds = (seconds + 1).coerceAtMost(WAIT_SECONDS))
        return when {
            // A start that is under way may still work, and it ends by itself.
            hasStart || later.seconds < WAIT_SECONDS -> later
            // The error of the last start says more than "it did not wake", unless somebody put it away.
            starts > 0 && isMine(session) -> later.over()
            else -> later.failedWith(whyNot(seenUp))
        }
    }

    /** Termix only has a say in the words on the screen, and about a PC that is out of reach, see [pcAsked]. */
    fun termixSaid(up: Boolean?): WakeWait = when {
        phase == WakePhase.SENDING || phase == WakePhase.OVER -> this
        up == null -> copy(seenUp = null)
        else -> copy(seenUp = up, upSince = (upSince ?: seconds).takeIf { up })
    }

    /**
     * The PC was asked whether it takes a stream. One that is [outOfReach] is started all the same once Termix has
     * said for a while that it is on: more waiting does not help then, and the start says why. Before that the PC
     * may still be off, and the way may open when it is on. When Termix says nothing at all, the last seconds are for
     * that start: "did not wake" would be a guess. [number] is for the start, if there is one.
     */
    fun pcAsked(answers: Boolean, outOfReach: Boolean, number: Long): WakeWait {
        val upForLong = upSince != null && seconds - upSince >= UP_FOR_LONG_SECONDS
        val lastChance = seenUp == null && seconds >= WAIT_SECONDS - LAST_SECONDS
        val startNow = answers || (outOfReach && (upForLong || lastChance))
        if (phase != WakePhase.WAITING || !startNow) return this
        return copy(phase = WakePhase.ASKED, starts = starts + 1, start = number)
    }

    /** The client has taken the start. [session] is what it shows now. */
    fun startTaken(session: StreamConnectionState): WakeWait =
        if (phase == WakePhase.ASKED) copy(phase = WakePhase.STARTING).sessionIs(session) else this

    /** The client shows something else, because of this wait or of another window. */
    fun sessionIs(session: StreamConnectionState): WakeWait = when (phase) {
        WakePhase.SENDING, WakePhase.WAITING -> if (session.status.isUnderWay) over() else this
        WakePhase.ASKED, WakePhase.OVER -> this
        WakePhase.STARTING -> when {
            // Another window ended it or started something else.
            !isMine(session) -> over()
            session.status == StreamConnectionStatus.Connecting -> this
            isWorthAnotherStart(session) -> copy(phase = WakePhase.WAITING)
            // It streams, it shows a PIN, or its error needs somebody.
            else -> over()
        }
    }

    private fun over() = if (phase == WakePhase.OVER) this else copy(phase = WakePhase.OVER)

    private fun failedWith(failure: WakeFailure, reason: String? = null) =
        copy(phase = WakePhase.OVER, failed = WakeState.Failed(host, failure, reason))

    private fun isMine(session: StreamConnectionState) = session.session?.start == start

    private fun isWorthAnotherStart(session: StreamConnectionState) =
        session.failure in WORTH_ANOTHER_START && starts < MAX_STARTS && seconds < WAIT_SECONDS

    companion object {
        const val WAIT_SECONDS = 120
        const val MAX_STARTS = 4

        /** Sunshine needs some seconds after its PC is up. */
        const val UP_FOR_LONG_SECONDS = 20

        /** Long enough for one more question to a PC that lets it time out. */
        const val LAST_SECONDS = 20

        /** A PC that has just woken up answers before it can stream. The other failures need the user. */
        private val WORTH_ANOTHER_START = setOf(
            StreamFailure.NO_ANSWER,
            StreamFailure.NOT_READY,
            StreamFailure.ENGINE,
            StreamFailure.TAILSCALE,
        )
    }
}
