package com.onyxlens.helix.ui.stream

import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.stream.WakeFailure
import com.onyxlens.helix.ui.state.WakeState

/** The words for a failure. They follow from where it happened, not from what the error text looks like. */
internal fun failureCopy(session: StreamConnectionState, name: String, app: String, host: LaunchHost?): FailureCopy {
    val reason = session.errorMessage?.lineSequence()?.firstOrNull()?.trim().orEmpty()
    val copy = when (session.failure) {
        StreamFailure.NO_ANSWER -> noAnswer(name, host)
        StreamFailure.REFUSED -> FailureCopy("$name did not start ${session.targetApp ?: "the stream"}", reason)
        StreamFailure.NOT_READY -> FailureCopy("$name is not ready to stream", reason)
        StreamFailure.PAIRING_UNKNOWN -> FailureCopy("$name did not accept the pairing", reason)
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
    offerWake = host?.canWake == true,
)

/** What to know about a PC that is not on, or null when it is on or nobody can tell. */
internal fun downHint(host: LaunchHost?): String? = when {
    host == null || !host.isDown -> null
    !host.canWake -> "Off or asleep. Helix has no way to wake it."
    host.status == HostStatus.SLEEPING -> "Asleep"
    else -> "Off or asleep"
}

internal fun wakeView(wake: WakeState): LaunchView {
    val name = wake.host.displayName
    return when (wake) {
        is WakeState.Waiting -> LaunchView.Waking(
            title = "Waking $name",
            detail = when {
                wake.starting -> "It is up. Starting video"
                wake.noWay -> "Helix cannot reach $name from here yet. It keeps trying."
                wake.seenUp == true -> "Termix says it is on. Waiting for Sunshine or Vibepollo."
                wake.seenUp == null -> "Termix does not answer. Helix keeps asking $name itself."
                else -> "It can take up to two minutes."
            },
            progress = wake.progress,
        )
        is WakeState.Failed -> notAwake(wake.failure, name, wake.reason)
    }
}

private fun notAwake(failure: WakeFailure, name: String, reason: String?) = when (failure) {
    WakeFailure.NO_DEVICE ->
        LaunchView.NotAwake("Termix cannot wake $name", "Add it to the Wake-on-LAN devices in Termix.")
    WakeFailure.REFUSED -> LaunchView.NotAwake("Termix did not wake $name", reason ?: "It gave no reason.")
    WakeFailure.NOT_SENT ->
        LaunchView.NotAwake("Termix did not answer", "The wake may not have gone out.", technical = reason)
    WakeFailure.UNREADABLE ->
        LaunchView.NotAwake("Helix could not read the answer of Termix", "The wake may have gone out.")
    WakeFailure.DID_NOT_WAKE -> LaunchView.NotAwake("$name did not wake", "It may be off or unplugged.")
    WakeFailure.UNKNOWN ->
        LaunchView.NotAwake("$name did not wake", "Termix did not answer either, so it may still be on its way.")
    WakeFailure.NO_WAY ->
        LaunchView.NotAwake("Helix cannot reach $name from here", "It may also still be off.", technical = reason)
    WakeFailure.ON_BUT_NO_WAY ->
        LaunchView.NotAwake("Helix cannot reach $name from here", "Termix says it is on.", technical = reason)
    WakeFailure.NOT_STREAMING ->
        LaunchView.NotAwake(
            "$name is on, but does not stream",
            "Check that Sunshine or Vibepollo is running, and that this device can reach $name.",
        )
}
