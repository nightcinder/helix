package com.onyxlens.helix.core.stream

import com.onyxlens.helix.core.model.TermixHost
import kotlinx.coroutines.flow.Flow

/** Wakes a PC and tells whether it is up, while a stream waits for it. */
interface PcWaker {
    /** False once the user is signed out, which ends every wait. */
    val signedIn: Flow<Boolean>

    /** Asks for the wake once. Null when it was sent, which does not mean yet that the PC wakes. */
    suspend fun wake(host: TermixHost): WakeRefusal?

    /** Whether [host] is up as far as Termix knows, or null when Termix did not say. */
    suspend fun isUp(host: TermixHost): Boolean?
}

/** Termix did not confirm the wake. [failure] tells whether it may have gone out, [reason] what Termix said. */
data class WakeRefusal(val failure: WakeFailure, val reason: String? = null)

/** How a wake can end without a stream. */
enum class WakeFailure {
    /** Termix knows no way to wake this PC. */
    NO_DEVICE,

    /** Termix answered and did not send it. */
    REFUSED,

    /** Termix did not answer, so it is not known whether the wake went out. */
    NOT_SENT,

    /** Termix answered something that Helix cannot read, so the wake may have gone out. */
    UNREADABLE,

    /** The time is over and nothing was seen of the PC. */
    DID_NOT_WAKE,

    /** The same, but Termix did not answer either, so the PC may be on. */
    UNKNOWN,

    /** The PC is on, but nothing on it takes streams. */
    NOT_STREAMING,

    /** No way leads to the PC from here, so it is not known whether it woke. */
    NO_WAY,

    /** No way leads to the PC from here, and Termix says that it is on. */
    ON_BUT_NO_WAY,
}
