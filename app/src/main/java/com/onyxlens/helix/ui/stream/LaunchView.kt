package com.onyxlens.helix.ui.stream

import androidx.compose.runtime.Immutable
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.stream.nv.DefaultNvGateway
import com.onyxlens.helix.ui.cockpit.showWakeBolt
import com.onyxlens.helix.ui.state.AppListStatus
import com.onyxlens.helix.ui.state.StreamViewportState
import com.onyxlens.helix.ui.state.WakeState

/** A PC on the launch screen. [canWake] is true when Termix or the build knows how to wake it. */
@Immutable
data class LaunchHost(val host: TermixHost, val status: HostStatus, val canWake: Boolean = false) {
    val isDown: Boolean get() = showWakeBolt(status)
}

/** The PCs as Termix knows them right now, and what can be done with them. */
@Immutable
data class LaunchHosts(
    /** Every Termix host, with the status the rest of the app shows, for resolving the streaming PC. */
    val hosts: List<LaunchHost>,
    /** False where the layout picks the PC elsewhere, as Tree does. The launch screen offers no other PCs then. */
    val pickHere: Boolean,
    val loading: Boolean,
    /** True when the last call to Termix failed, so an empty list proves nothing. */
    val failed: Boolean,
    val onRefresh: () -> Unit,
    /** Wakes the PC and starts the stream by itself when it is up. */
    val onWake: (TermixHost) -> Unit,
    /** Goes to the place of a PC that streams while another one is picked. */
    val onShowStream: (TermixHost) -> Unit,
    /** The real Moonlight hosts to offer; null keeps [hosts] (tests and callers with pre-filtered lists). */
    val pickable: List<LaunchHost>? = null,
) {
    /** The PCs to pick from on the launch screen: only real Moonlight hosts, never every Termix host. */
    val choices: List<LaunchHost> get() = if (pickHere) pickable ?: hosts else emptyList()
}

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

    /** [hint] is the one line under Start. With [wakeFirst] Start wakes the PC and waits for it. */
    data class Ready(val hint: String?, val wakeFirst: Boolean) : LaunchView

    data class Waking(val title: String, val detail: String, val progress: Float) : LaunchView

    data class NotAwake(val title: String, val detail: String, val technical: String? = null) : LaunchView

    data class NoApps(val loading: Boolean) : LaunchView

    /**
     * Another app runs on the PC. [title] is null when the PC does not list the app that runs. [failed] is set when a
     * start did not work: whoever chose to close that app must hear that it is still there, and why.
     */
    data class AppRunning(val title: String?, val failed: FailureCopy? = null) : LaunchView

    data class Pairing(val pin: String) : LaunchView

    data class Connecting(val stage: String?) : LaunchView

    data class Reconnecting(val tryNumber: Int) : LaunchView

    data class SignIn(val url: String) : LaunchView

    data class Failed(val copy: FailureCopy) : LaunchView

    /** Another PC than the picked one streams. [host] is null when Termix does not list that PC any more. */
    data class OtherStreams(val name: String, val connecting: Boolean, val host: TermixHost?) : LaunchView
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
internal fun launchHost(ui: StreamViewportState, hosts: LaunchHosts): LaunchHost? {
    val picked = ui.selectedHost
    // What Termix said about a PC when it was picked is old news once it is not in the list any more.
    if (picked != null) {
        return hosts.hosts.firstOrNull { it.host.isSamePcAs(picked) } ?: LaunchHost(picked, HostStatus.UNKNOWN)
    }
    return hosts.hosts.firstOrNull { ui.config.hostIp.isNotBlank() && it.host.ip == ui.config.hostIp }
}

/** The name of the PC the session is with. Another window can stream from another PC than the one picked here. */
internal fun sessionHostName(ui: StreamViewportState, hosts: LaunchHosts): String {
    val target = ui.streamState.targetHostIp
    val here = launchHost(ui, hosts)?.host?.displayName ?: ui.hostName
    if (target.isBlank() || target == ui.config.hostIp) return here ?: "the PC"
    return hosts.hosts.firstOrNull { it.host.ip == target }?.host?.displayName
        ?: ui.streamState.session?.hostName
        ?: target
}

/**
 * Picks the one thing to show. [askedAboutApp] is true after Start was pressed while another app runs, [away] when
 * the device is not at home.
 */
internal fun launchView(
    ui: StreamViewportState,
    hosts: LaunchHosts,
    askedAboutApp: Boolean,
    away: Boolean,
): LaunchView {
    val underWay = ui.streamState.status.isUnderWay
    return when {
        anotherPcStreams(ui) -> LaunchView.OtherStreams(
            name = sessionHostName(ui, hosts),
            connecting = ui.streamState.status != StreamConnectionStatus.Connected,
            host = hosts.hosts.firstOrNull { it.host.ip == ui.streamState.session?.hostIp }?.host,
        )
        // Why a PC did not wake is old news once a stream is under way.
        ui.wake is WakeState.Failed && underWay -> sessionView(ui, hosts, askedAboutApp, away)
        ui.wake != null && ui.streamState.status != StreamConnectionStatus.Pairing -> wakeView(ui.wake)
        else -> sessionView(ui, hosts, askedAboutApp, away)
    }
}

private fun sessionView(
    ui: StreamViewportState,
    hosts: LaunchHosts,
    askedAboutApp: Boolean,
    away: Boolean,
): LaunchView = when (ui.streamState.status) {
    StreamConnectionStatus.Pairing -> LaunchView.Pairing(ui.streamState.pairingPin.orEmpty())
    // Connected is only seen here while the screen fades out over the first picture.
    StreamConnectionStatus.Connecting, StreamConnectionStatus.Connected -> LaunchView.Connecting(ui.streamState.stage)
    StreamConnectionStatus.Reconnecting -> LaunchView.Reconnecting(ui.streamState.reconnectTry)
    else -> restingView(ui, hosts, askedAboutApp, away)
}

/** No session is under way. An error of another PC is not news about this one. */
private fun restingView(
    ui: StreamViewportState,
    hosts: LaunchHosts,
    askedAboutApp: Boolean,
    away: Boolean,
): LaunchView {
    val session = ui.streamState
    val host = launchHost(ui, hosts)
    val name = host?.host?.displayName ?: ui.hostName
    val aboutThisHost = session.targetHostIp == ui.config.hostIp
    val listsNothing = ui.appPicker.catalog?.apps?.isEmpty() == true && ui.appPicker.status in APPS_KNOWN
    return when {
        name == null && (hosts.hosts.isEmpty() || (hosts.pickHere && hosts.choices.isEmpty())) ->
            LaunchView.NoHosts(hosts.loading, hosts.failed)
        name == null -> LaunchView.ChooseHost
        listsNothing -> LaunchView.NoApps(loading = ui.appPicker.status == AppListStatus.Loading)
        session.status == StreamConnectionStatus.Error && aboutThisHost -> failedView(ui, name, host)
        askedAboutApp && otherAppRunning(ui) -> LaunchView.AppRunning(ui.appPicker.catalog?.runningApp?.title)
        else -> LaunchView.Ready(
            hint = readyHint(ui, name, host, away, session.errorMessage.takeIf { aboutThisHost }),
            wakeFirst = startWakes(ui, host),
        )
    }
}

private fun failedView(ui: StreamViewportState, name: String, host: LaunchHost?): LaunchView {
    val session = ui.streamState
    val loginUrl = session.loginUrl
    val copy = failureCopy(session, name, ui.config.appTitle, host)
    val listIsNew = ui.appPicker.status == AppListStatus.Loaded
    return when {
        session.failure == StreamFailure.TAILSCALE_SIGN_IN && loginUrl != null -> LaunchView.SignIn(loginUrl)
        // The PC said no because of an app that was not running when the list was read. Now it is known. A list that
        // could not be read again proves nothing about what runs.
        session.failure == StreamFailure.REFUSED && listIsNew && otherAppRunning(ui) ->
            LaunchView.AppRunning(ui.appPicker.catalog?.runningApp?.title, copy)
        else -> LaunchView.Failed(copy)
    }
}

/**
 * Why Start cannot work, where that is certain before it is pressed: only with the path that always goes through
 * Tailscale. Otherwise the direct way is tried first, and nobody knows yet whether it is open.
 */
private fun startRefusal(ui: StreamViewportState): String? =
    ui.awayRefusal.takeIf { ui.config.transportMode == StreamTransportMode.TAILNET }

/** Waking a PC that no stream can reach would lead nowhere. */
private fun startWakes(ui: StreamViewportState, host: LaunchHost?): Boolean =
    host != null && host.isDown && host.canWake && startRefusal(ui) == null

/** The way the stream takes from away. With the direct path there is nothing to say about it. */
private fun wayHint(ui: StreamViewportState): String? = when (ui.config.transportMode) {
    StreamTransportMode.TAILNET -> "Away from home, through Tailscale"
    StreamTransportMode.AUTO -> "Away from home, through Tailscale if needed".takeIf { ui.awayRefusal == null }
    else -> null
}

private fun readyHint(
    ui: StreamViewportState,
    name: String,
    host: LaunchHost?,
    away: Boolean,
    ended: String?,
): String? {
    val picker = ui.appPicker
    val refusal = startRefusal(ui)
    val down = downHint(host)
    return when {
        ended != null -> ended
        refusal != null -> refusal
        down != null -> down
        ui.streamState.status == StreamConnectionStatus.NotPaired || picker.status == AppListStatus.Unpaired ->
            "Not paired yet. Start shows a PIN to type on $name."
        picker.status == AppListStatus.Error -> "$name did not send its app list. Start opens ${ui.config.appTitle}."
        away -> wayHint(ui)
        else -> null
    }
}
