package com.onyxlens.helix.ui.workspace

import com.onyxlens.helix.core.model.AlertSeverity
import com.onyxlens.helix.core.model.AlertSource
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.state.MonitoringUiState
import java.util.concurrent.TimeUnit

/** What the alert list says. Pure, so it is unit tested without a screen. */

/** The alerts in the rail. "All clear" is a promise, so it needs an answer from every source. */
internal fun alertSummary(state: MonitoringUiState): Line = when {
    state.activeAlertCount > 0 -> Line("${state.activeAlertCount} open", Tone.WARNING)
    !state.hasLoaded -> Line("Checking")
    state.watchersSetUp.isEmpty() -> Line("Not set up")
    state.sourceErrors.isNotEmpty() -> Line("Not all checked", Tone.WARNING)
    else -> Line("All clear")
}

internal fun checkedLabel(updatedMs: Long, nowMs: Long): String {
    val seconds = TimeUnit.MILLISECONDS.toSeconds(nowMs - updatedMs)
    return if (seconds < TimeUnit.MINUTES.toSeconds(1)) "Checked just now" else "Checked ${span(seconds)} ago"
}

/** Where it is, what the source says about it, and for how long. */
internal fun alertLine(alert: MonitoringAlert, host: TermixHost?, nowMs: Long): Line {
    val where = host?.displayName ?: alert.targetHostName ?: alert.instance
    val since = alert.triggeredAtEpochMs?.takeIf { it in 1..nowMs }
        ?.let { "for " + span(TimeUnit.MILLISECONDS.toSeconds(nowMs - it)) }
    val parts = listOfNotNull(where, alert.summary.takeIf { it != alert.title }, since)
        .filter { it.isNotBlank() }
        .distinct()
    val tone = when (alert.severity) {
        AlertSeverity.CRITICAL -> Tone.ERROR
        AlertSeverity.WARNING -> Tone.WARNING
        AlertSeverity.INFO -> Tone.NORMAL
    }
    val text = parts.joinToString(", ")
    // The name of a host keeps its own spelling; "host unknown" starts a line here.
    return Line(if (host == null) text.replaceFirstChar { it.uppercase() } else text, tone)
}

/** Instead of the list, when it is empty. */
internal fun noAlertsText(state: MonitoringUiState): String = when {
    state.sourceErrors.keys.containsAll(state.watchersSetUp) -> "Helix cannot tell whether anything is wrong."
    state.sourceErrors.isEmpty() -> "Nothing is wrong."
    else -> "No alerts from the sources that answered."
}

/** Which sources answered, in one line. */
internal fun sourcesLine(state: MonitoringUiState): Line {
    val asked = state.sourcesSetUp
    val silent = asked.filter { it in state.sourceErrors }
    val answered = asked - silent.toSet()
    return when {
        asked.isEmpty() -> Line("No alert source is set up. Add Prometheus or Grafana in Settings.")
        silent.isNotEmpty() -> {
            // Alerts from a source that also reports an error: it answered, but something is missing.
            val inPart = state.snapshot.alerts.any { it.source in silent }
            val how = if (inPart) "did not answer in full" else "did not answer"
            Line("${named(silent)} $how.${theOthers(answered.size)}", Tone.WARNING)
        }
        state.watchersSetUp.isEmpty() ->
            Line("Diun answered, but it only finds newer images. Add Prometheus or Grafana in Settings.")
        answered.size == 1 -> Line("${named(answered)} answered.")
        answered.size == 2 -> Line("${named(answered)} both answered.")
        else -> Line("${named(answered)} all answered.")
    }
}

private fun theOthers(count: Int): String = when (count) {
    0 -> ""
    1 -> " The other one did."
    2 -> " The other two did."
    else -> " The other three did."
}

private fun named(sources: List<AlertSource>): String {
    val names = sources.map(::sourceName)
    return if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()
}

internal fun sourceName(source: AlertSource): String = when (source) {
    AlertSource.GRAFANA -> "Grafana"
    AlertSource.UPTIME_KUMA -> "Uptime Kuma"
    AlertSource.DIUN -> "Diun"
    AlertSource.PROMETHEUS -> "Prometheus"
}

internal fun updatesTitle(count: Int): String = if (count == 1) "1 newer image" else "$count newer images"

/** Diun gives the image with its registry; the last part is the one people know it by. */
internal fun imageName(update: MonitoringAlert): String = update.summary.substringAfterLast('/')
