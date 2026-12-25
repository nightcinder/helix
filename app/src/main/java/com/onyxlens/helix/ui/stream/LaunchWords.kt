package com.onyxlens.helix.ui.stream

import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamFailure

/** The words for a failure. They follow from where it happened, not from what the error text looks like. */
internal fun failureCopy(session: StreamConnectionState, name: String, app: String, host: LaunchHost?): FailureCopy {
    val reason = session.errorMessage?.lineSequence()?.firstOrNull()?.trim().orEmpty()
    val copy = when (session.failure) {
        StreamFailure.NO_ANSWER -> noAnswer(name, host)
        StreamFailure.REFUSED -> FailureCopy("$name did not start ${session.targetApp ?: "the stream"}", reason)
        StreamFailure.AWAY_FROM_HOME -> FailureCopy("$name cannot stream from here", reason)
        StreamFailure.TAILSCALE, StreamFailure.TAILSCALE_SIGN_IN -> FailureCopy("Tailscale is not ready", reason)
        StreamFailure.ENGINE ->
            FailureCopy("The video did not start", "$name answered, but no picture came.", technical = reason)
        StreamFailure.LOST ->
            FailureCopy("The stream broke off", "The connection to $name was lost.", technical = reason)
        null -> FailureCopy("The stream did not start", "Helix does not know why.", technical = reason)
        else -> pairingCopy(session.failure, name, reason)
    }
    // Another app is chosen since. The button opens that one, so "Try again" would be wrong.
    return if (session.targetApp == null || session.targetApp == app) copy else copy.copy(retry = "Open $app")
}

private fun pairingCopy(failure: StreamFailure, name: String, reason: String): FailureCopy = when (failure) {
    StreamFailure.NOT_PAIRED -> FailureCopy(
        "$name does not know this device",
        "Pairing shows a PIN to type on $name.",
        retry = "Pair again",
    )
    StreamFailure.PIN_REJECTED -> FailureCopy("$name rejected the PIN", "The next try shows a new one.")
    StreamFailure.PAIRING_BUSY ->
        FailureCopy("$name is already pairing", "Another pairing is open there. Wait a minute, then try again.")
    else -> FailureCopy("$name did not pair", "The next try shows a new PIN.", technical = reason)
}

private fun noAnswer(name: String, host: LaunchHost?) = FailureCopy(
    title = "$name did not respond",
    detail = if (host?.status == HostStatus.ONLINE) {
        "Termix says it is on. Check that Sunshine or Vibepollo is running."
    } else {
        "It may be asleep or off the network."
    },
    retry = "Retry",
    offerWake = host != null && (host.canWake || host.isDown),
)
