package com.onyxlens.helix.ui.stream

import androidx.compose.runtime.Immutable
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolWakeResult
import com.onyxlens.helix.stream.nv.DefaultNvGateway
import com.onyxlens.helix.ui.cockpit.showWakeBolt
import com.onyxlens.helix.ui.state.AppListStatus
import com.onyxlens.helix.ui.state.StreamViewportState

/** A PC on the launch screen. [canWake] is true when Termix or the build knows how to wake it. */
@Immutable
data class LaunchHost(val host: TermixHost, val status: HostStatus, val canWake: Boolean = false) {
    val isDown: Boolean get() = showWakeBolt(status)
}

/** The PCs of a layout that picks them on the launch screen, and what can be done with them. */
@Immutable
data class LaunchHosts(
    val hosts: List<LaunchHost>,
    val loading: Boolean,
    /** True when the last call to Termix failed, so an empty list proves nothing. */
    val failed: Boolean,
    val onRefresh: () -> Unit,
    val onWake: (TermixHost) -> Unit,
    /** What became of the last wake that was sent. */
    val wake: WolWakeResult? = null,
)

/** What a failed stream says. [technical] is the error itself, where the words above it explain little. */
@Immutable
internal data class FailureCopy(
    val title: String,
    val detail: String,
    val retry: String = "Try again",
    val technical: String? = null,
    val offerWake: Boolean = false,
)

/** What the launch screen shows. Exactly one of these at a time. */
@Immutable
internal sealed interface LaunchView {
    data class NoHosts(val loading: Boolean, val failed: Boolean) : LaunchView

    /** There are PCs, but none was picked. */
    data object ChooseHost : LaunchView

    /** [hint] is the one line under Start. */
    data class Ready(val hint: String?, val down: Boolean) : LaunchView

    data class NoApps(val loading: Boolean) : LaunchView

    /** Another app runs on the PC. [title] is null when the PC does not list the app that runs. */
    data class AppRunning(val title: String?) : LaunchView

    data class Pairing(val pin: String) : LaunchView

    data class Connecting(val stage: String?) : LaunchView

    data object Reconnecting : LaunchView

    data class SignIn(val url: String) : LaunchView

    data class Failed(val copy: FailureCopy) : LaunchView
}

/** While an empty list is read again it still is the last thing known. After an error it is not. */
private val APPS_KNOWN = setOf(AppListStatus.Loaded, AppListStatus.Loading)

/** True when another app runs on the PC and starting the chosen one would close it. */
internal fun otherAppRunning(ui: StreamViewportState): Boolean {
    val catalog = ui.appPicker.catalog ?: return false
    val besideOthers = DefaultNvGateway.CONCURRENT_APP_TITLES.any { it.equals(ui.config.appTitle, ignoreCase = true) }
    return catalog.currentGame != 0 && catalog.currentGame != ui.config.appId && !besideOthers
}

/** The PC the launch screen is about: the picked one, else the one in [hosts] at the configured address. */
internal fun launchHost(ui: StreamViewportState, hosts: LaunchHosts?): LaunchHost? {
    val picked = ui.selectedHost
    val listed = hosts?.hosts.orEmpty()
    if (picked != null) return listed.firstOrNull { it.host.id == picked.id } ?: LaunchHost(picked, picked.status)
    return listed.firstOrNull { ui.config.hostIp.isNotBlank() && it.host.ip == ui.config.hostIp }
}

/** The name of the PC the session is with. Another window can stream from another PC than the one picked here. */
internal fun sessionHostName(ui: StreamViewportState, hosts: LaunchHosts?): String {
    val target = ui.streamState.targetHostIp
    val here = launchHost(ui, hosts)?.host?.displayName ?: ui.hostName
    if (target.isBlank() || target == ui.config.hostIp) return here ?: "the PC"
    return hosts?.hosts?.firstOrNull { it.host.ip == target }?.host?.displayName ?: target
}

/**
 * Picks the one thing to show. [askedAboutApp] is true after Start was pressed while another app runs, [away] when
 * the device is not at home.
 */
internal fun launchView(
    ui: StreamViewportState,
    hosts: LaunchHosts?,
    askedAboutApp: Boolean,
    away: Boolean,
): LaunchView = when (ui.streamState.status) {
    StreamConnectionStatus.Pairing -> LaunchView.Pairing(ui.streamState.pairingPin.orEmpty())
    // Connected is only seen here while the screen fades out over the first picture.
    StreamConnectionStatus.Connecting, StreamConnectionStatus.Connected -> LaunchView.Connecting(ui.streamState.stage)
    StreamConnectionStatus.Reconnecting -> LaunchView.Reconnecting
    else -> restingView(ui, hosts, askedAboutApp, away)
}

/** No session is under way. An error of another PC is not news about this one. */
private fun restingView(
    ui: StreamViewportState,
    hosts: LaunchHosts?,
    askedAboutApp: Boolean,
    away: Boolean,
): LaunchView {
    val session = ui.streamState
    val host = launchHost(ui, hosts)
    val name = host?.host?.displayName ?: ui.hostName
    val aboutThisHost = session.targetHostIp == ui.config.hostIp
    val listsNothing = ui.appPicker.catalog?.apps?.isEmpty() == true && ui.appPicker.status in APPS_KNOWN
    return when {
        name == null && hosts?.hosts?.isEmpty() == true -> LaunchView.NoHosts(hosts.loading, hosts.failed)
        name == null -> LaunchView.ChooseHost
        session.status == StreamConnectionStatus.Error && aboutThisHost -> failedView(ui, name, host)
        listsNothing -> LaunchView.NoApps(loading = ui.appPicker.status == AppListStatus.Loading)
        askedAboutApp && otherAppRunning(ui) -> LaunchView.AppRunning(ui.appPicker.catalog?.runningApp?.title)
        else -> LaunchView.Ready(
            hint = readyHint(ui, name, host, away, session.errorMessage.takeIf { aboutThisHost }),
            down = host?.isDown == true,
        )
    }
}

private fun failedView(ui: StreamViewportState, name: String, host: LaunchHost?): LaunchView {
    val session = ui.streamState
    val loginUrl = session.loginUrl
    return when {
        session.failure == StreamFailure.TAILSCALE_SIGN_IN && loginUrl != null -> LaunchView.SignIn(loginUrl)
        // The PC said no because of an app that was not running when the list was read. Now it is known.
        session.failure == StreamFailure.REFUSED && otherAppRunning(ui) ->
            LaunchView.AppRunning(ui.appPicker.catalog?.runningApp?.title)
        else -> LaunchView.Failed(failureCopy(session, name, ui.config.appTitle, host))
    }
}

/** The words for a failure. They follow from where it happened, not from what the error text looks like. */
internal fun failureCopy(session: StreamConnectionState, name: String, app: String, host: LaunchHost?): FailureCopy {
    val reason = session.errorMessage?.lineSequence()?.firstOrNull()?.trim().orEmpty()
    return when (session.failure) {
        StreamFailure.NO_ANSWER -> noAnswer(name, host)
        StreamFailure.REFUSED -> FailureCopy("$name did not start $app", reason)
        StreamFailure.AWAY_FROM_HOME -> FailureCopy("$name cannot stream from here", reason)
        StreamFailure.TAILSCALE, StreamFailure.TAILSCALE_SIGN_IN -> FailureCopy("Tailscale is not ready", reason)
        StreamFailure.ENGINE ->
            FailureCopy("The video did not start", "$name answered, but no picture came.", technical = reason)
        StreamFailure.LOST ->
            FailureCopy("The stream broke off", "The connection to $name was lost.", technical = reason)
        null -> FailureCopy("The stream did not start", "Helix does not know why.", technical = reason)
        else -> pairingCopy(session.failure, name, reason)
    }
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

private fun readyHint(
    ui: StreamViewportState,
    name: String,
    host: LaunchHost?,
    away: Boolean,
    ended: String?,
): String? {
    val picker = ui.appPicker
    return when {
        ended != null -> ended
        host?.status == HostStatus.SLEEPING -> "Asleep"
        host?.status == HostStatus.OFFLINE -> "Off or asleep"
        away && ui.awayRefusal != null -> ui.awayRefusal
        ui.streamState.status == StreamConnectionStatus.NotPaired || picker.status == AppListStatus.Unpaired ->
            "Not paired yet. Start shows a PIN to type on $name."
        picker.status == AppListStatus.Error -> "$name did not send its app list. Start opens ${ui.config.appTitle}."
        away && ui.config.transportMode != StreamTransportMode.DIRECT_UDP -> "Away from home, through Tailscale"
        else -> null
    }
}
