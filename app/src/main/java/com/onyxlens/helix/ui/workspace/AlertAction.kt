package com.onyxlens.helix.ui.workspace

import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.state.ActionPhase
import com.onyxlens.helix.ui.state.RowAction
import com.onyxlens.helix.ui.state.RowKey
import com.onyxlens.helix.ui.state.RowVerb
import com.onyxlens.helix.ui.state.WorkspaceUiState

/** The one button of an alert, and what came of pressing it. */
internal class AlertAction(
    val label: String,
    val busy: Boolean = false,
    val note: Line? = null,
    val run: () -> Unit,
)

/** For the tree, which has no page for a host. */
internal fun terminalAction(host: TermixHost?, open: (TermixHost) -> Unit): AlertAction? =
    host?.takeIf { it.enableTerminal }?.let { AlertAction("Terminal") { open(it) } }

/** Start when the thing that is down is a stopped container, else the way to the host. */
internal fun workspaceAction(
    host: TermixHost?,
    container: DockerContainer?,
    last: RowAction?,
    open: (TermixHost) -> Unit,
    start: (TermixHost, DockerContainer) -> Unit,
): AlertAction? {
    return when {
        host == null -> null
        container == null || container.isRunning ->
            AlertAction("Open", note = last?.doneNote(container)) { open(host) }
        else -> {
            // The button starts, so only a start can be tried again. Why a restart failed still helps; a stop does not.
            val own = last?.takeIf { it.verb != RowVerb.STOP }
            val wrong = own?.phase == ActionPhase.FAILED || own?.phase == ActionPhase.UNSEEN
            AlertAction(
                label = if (wrong && own?.verb == RowVerb.START) "Try again" else "Start",
                busy = last?.phase == ActionPhase.BUSY,
                note = stoppedNote(container, own),
                run = { start(host, container) },
            )
        }
    }
}

/** What came of the last action, unless that was in an outage before the one that is open since [openSince]. */
internal fun WorkspaceUiState.lastActionIn(key: RowKey, openSince: Long?): RowAction? =
    actions[key]?.takeIf { it.phase == ActionPhase.BUSY || (endedAt[key] ?: 0L) >= (openSince ?: 0L) }

/** Docker's "Exited (1) 2 minutes ago" was true when the containers were read, which can be long before the alert. */
private val AGE = Regex("""\s+(\d+|Less than|About).*\bago$""")

/** Without a start of our own, what Docker says: "Exited (1)". A crash after a start shows there too. */
private fun stoppedNote(container: DockerContainer, last: RowAction?): Line? = when (last?.phase) {
    ActionPhase.FAILED -> Line(failedText(container, last), Tone.ERROR)
    ActionPhase.UNSEEN -> unseenLine(container, last)
    else -> container.status.replace(AGE, "").takeIf { it.isNotBlank() }?.let { Line("${container.displayName}: $it") }
}

private fun failedText(container: DockerContainer, action: RowAction): String =
    listOfNotNull("${container.displayName} ${action.verb.failed}", action.reason).joinToString(". ")

private fun RowAction.doneNote(container: DockerContainer?): Line? =
    if (container != null && phase == ActionPhase.DONE && verb == RowVerb.START) {
        Line("${container.displayName}, ${verb.done}")
    } else {
        null
    }

/** Only Uptime Kuma watches single services, and only "down" is worth a start. */
internal fun MonitoringAlert.isServiceDown(): Boolean = source == AlertSource.UPTIME_KUMA && state == "down"

/**
 * The container an Uptime Kuma monitor is about: the one with the name of the monitor, or of that compose service.
 * Null when none has it or more than one does, because starting the wrong container is worse than no button.
 */
internal fun containerOf(alert: MonitoringAlert, containers: List<DockerContainer>): DockerContainer? {
    val monitor = plain(alert.title.removeSuffix(" is down"))
    if (!alert.isServiceDown() || monitor.isEmpty()) return null
    return containers.singleOrNull { plain(it.displayName) == monitor || plain(it.composeService()) == monitor }
}

private val INSTANCE_NUMBER = Regex("""[-_]\d+$""")

/** "grafana" of "monitoring-grafana-1" in the stack "monitoring"; empty for a container with a name of its own. */
private fun DockerContainer.composeService(): String {
    val stack = stackName.orEmpty()
    val rest = displayName.removePrefix("$stack-").removePrefix("${stack}_")
    return if (stack.isEmpty() || rest == displayName) "" else rest.replace(INSTANCE_NUMBER, "")
}

private fun plain(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }
