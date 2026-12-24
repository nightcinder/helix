@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.onyxlens.helix.core.model.MonitoringAlert
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.state.MonitoringUiState
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixDivider
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import kotlinx.coroutines.delay

private const val CHECK_EVERY_MS = 30_000L

/**
 * What is wrong now, which sources said so, and under that the newer images. It checks again while it shows.
 * [onTryAgain] is told of a press on "Try again", before the check that comes of it.
 */
@Composable
internal fun AlertList(
    state: MonitoringUiState,
    hosts: List<TermixHost>,
    onCheck: () -> Unit,
    onTryAgain: () -> Unit,
    action: (MonitoringAlert, TermixHost?) -> AlertAction?,
    modifier: Modifier = Modifier,
) {
    // At first the hosts are still on their way. Once there is a result it has to stay fresh, also without hosts.
    val now = checkedNow(state, canCheck = hosts.isNotEmpty() || state.hasLoaded, onCheck = onCheck)
    // Only for a press: the check that runs by itself should not make the button blink.
    var pressed by remember { mutableStateOf(false) }
    LaunchedEffect(state.isLoading) { if (!state.isLoading) pressed = false }
    val tryAgain = @Composable {
        HelixButton(
            label = "Try again",
            onClick = {
                pressed = true
                onTryAgain()
                // The check that is running is the answer to this press.
                if (!state.isLoading) onCheck()
            },
            variant = HelixButtonVariant.Secondary,
            pending = pressed && state.isLoading,
        )
    }
    var updatesOpen by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "title") { Title(state, now) }
        if (!state.hasLoaded) {
            item(key = "loading") {
                if (hosts.isEmpty() && !state.isLoading) NoHostsYet(tryAgain) else LoadingRows()
            }
            return@LazyColumn
        }
        item(key = "open") { OpenAlerts(state, hosts, now, action) }
        item(key = "sources") { Sources(state, tryAgain) }
        updates(state.imageUpdates, updatesOpen, now) { updatesOpen = !updatesOpen }
    }
}

/** Checks on opening and every half minute. Gives the time that "4 minutes ago" is counted from. */
@Composable
private fun checkedNow(state: MonitoringUiState, canCheck: Boolean, onCheck: () -> Unit): Long {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val loading by rememberUpdatedState(state.isLoading)
    val check by rememberUpdatedState(onCheck)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.snapshot.lastUpdatedEpochMs) { now = System.currentTimeMillis() }
    LaunchedEffect(lifecycle, canCheck) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                if (canCheck && !loading) check()
                delay(CHECK_EVERY_MS)
            }
        }
    }
    return now
}

@Composable
private fun Title(state: MonitoringUiState, now: Long) {
    Column {
        Text(
            "Alerts",
            style = MaterialTheme.typography.headlineSmall,
            color = HelixText,
            modifier = Modifier.semantics { heading() },
        )
        Quiet(state.snapshot.lastUpdatedEpochMs?.let { checkedLabel(it, now) } ?: "Not checked yet")
    }
}

@Composable
private fun NoHostsYet(tryAgain: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Quiet("Alerts show up here once Termix has sent the hosts.")
        tryAgain()
    }
}

@Composable
private fun OpenAlerts(
    state: MonitoringUiState,
    hosts: List<TermixHost>,
    now: Long,
    actionFor: (MonitoringAlert, TermixHost?) -> AlertAction?,
) {
    val alerts = state.openAlerts
    if (alerts.isEmpty() && state.watchersSetUp.isEmpty()) return
    if (alerts.isEmpty()) {
        Text(noAlertsText(state), style = MaterialTheme.typography.titleMedium, color = HelixText)
        return
    }
    Column(modifier = Modifier.fillMaxWidth().tile()) {
        alerts.forEachIndexed { index, alert ->
            if (index > 0) HorizontalDivider(color = HelixDivider)
            val host = MonitoringViewModel.resolveAlertTargetHost(alert, hosts)
            val action = actionFor(alert, host)
            TileRow(alert.title, alertLine(alert, host, now), severityName(alert), action?.note) {
                if (action != null) {
                    HelixButton(
                        label = action.label,
                        onClick = action.run,
                        variant = HelixButtonVariant.Secondary,
                        pending = action.busy,
                        modifier = Modifier.semantics { contentDescription = "${action.label}, ${alert.title}" },
                    )
                }
            }
        }
    }
}

@Composable
private fun TileRow(
    title: String,
    line: Line,
    severity: String? = null,
    note: Line? = null,
    action: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val spoken = Modifier.semantics(mergeDescendants = true) { severity?.let { stateDescription = it } }
        Column(modifier = Modifier.weight(1f).then(spoken)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = HelixText)
            if (line.text.isNotEmpty()) {
                Text(
                    line.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = line.tone.color(HelixTextSecondary),
                )
            }
            if (note != null) {
                Text(
                    note.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = note.tone.color(HelixTextSecondary),
                    // Docker puts the reason at the end.
                    maxLines = 10,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        action()
    }
}

@Composable
private fun Sources(state: MonitoringUiState, tryAgain: @Composable () -> Unit) {
    val line = sourcesLine(state)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(line.text, style = MaterialTheme.typography.bodyMedium, color = line.tone.color(HelixTextSecondary))
        if (state.sourceErrors.isEmpty()) return@Column
        // Two sources that share one cause say it once.
        state.sourceErrors.values.distinct().forEach { Quiet(it) }
        tryAgain()
    }
}

private fun LazyListScope.updates(updates: List<MonitoringAlert>, open: Boolean, now: Long, onToggle: () -> Unit) {
    if (updates.isEmpty()) return
    item(key = "updates-title") {
        Text(
            "Updates",
            style = MaterialTheme.typography.bodyMedium,
            color = HelixTextSecondary,
            modifier = Modifier.padding(top = 8.dp).semantics { heading() },
        )
    }
    item(key = "updates") {
        Column(modifier = Modifier.fillMaxWidth().tile()) {
            val names = Line(updates.joinToString { imageName(it) })
            TileRow(updatesTitle(updates.size), if (open) Line("") else names) {
                HelixButton(
                    label = if (open) "Close" else "Review",
                    onClick = onToggle,
                    variant = HelixButtonVariant.Secondary,
                    modifier = Modifier.semantics { stateDescription = if (open) "Open" else "Closed" },
                )
            }
            if (!open) return@Column
            updates.forEach { update ->
                HorizontalDivider(color = HelixDivider)
                val found = modifiedLabel(update.triggeredAtEpochMs, now)?.let { "Found ${it.lowercaseFirst()}" }
                TileRow(imageName(update), Line(listOfNotNull(update.summary, found).joinToString("\n"))) {}
            }
        }
    }
}

private fun String.lowercaseFirst(): String = replaceFirstChar { it.lowercase() }
