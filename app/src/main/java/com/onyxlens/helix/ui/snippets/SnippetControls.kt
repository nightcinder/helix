@file:OptIn(ExperimentalLayoutApi::class)
@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.snippets

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.parts.rememberKeepInSight
import com.onyxlens.helix.ui.state.SnippetsState
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixFilterChip
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixTextSecondary

/** From this width the search and the hosts stand side by side. */
private val WideWidth = 560.dp

/** Below this width they never do, however low the page is: nobody could read what is in the search field. */
private val NarrowWidth = 400.dp
private const val HOSTS_SHARE = 0.5f
private val ControlsGap = 12.dp

/** More hosts than this stand in one row that scrolls, or they would push the snippets off the page. */
private const val MOST_WRAPPED = 8

/** Narrow comes before low: a narrow page never puts the hosts beside the search field, however low it is. */
@Composable
internal fun SnippetControls(
    state: SnippetsState,
    hosts: List<TermixHost>,
    host: TermixHost?,
    width: Dp,
    low: Boolean,
) {
    val narrow = width < NarrowWidth
    val lines = when {
        !low && hosts.size <= MOST_WRAPPED -> HostLines.WRAPPED
        narrow || !low -> HostLines.UNDER_LABEL
        else -> HostLines.ONE_ROW
    }
    SearchAndHosts(
        sideBySide = !narrow && (low || width >= WideWidth),
        search = { SearchField(state.query, onQuery = { state.query = it }) },
        hosts = { HostChoice(hosts, host, state::pick, lines) },
    )
}

/** One layout for both ways, so that the field keeps its place, its focus and the keyboard when the phone turns. */
@Composable
private fun SearchAndHosts(sideBySide: Boolean, search: @Composable () -> Unit, hosts: @Composable () -> Unit) {
    Layout(contents = listOf(search, hosts), modifier = Modifier.fillMaxWidth()) { (field, choice), constraints ->
        val gap = ControlsGap.roundToPx()
        val width = constraints.maxWidth
        val most = if (sideBySide) (width * HOSTS_SHARE).toInt() else width
        val chips = choice.first().measure(Constraints(minWidth = if (sideBySide) 0 else width, maxWidth = most))
        val box = field.first().measure(Constraints.fixedWidth(if (sideBySide) width - gap - chips.width else width))
        if (sideBySide) {
            val height = maxOf(box.height, chips.height)
            layout(width, height) {
                box.placeRelative(0, (height - box.height) / 2)
                chips.placeRelative(box.width + gap, (height - chips.height) / 2)
            }
        } else {
            layout(width, box.height + gap + chips.height) {
                box.placeRelative(0, 0)
                chips.placeRelative(0, box.height + gap)
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        placeholder = { Text("Search snippets", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(HelixIcons.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
        shape = RoundedCornerShape(CornerLarge),
        singleLine = true,
    )
}

private enum class HostLines { WRAPPED, ONE_ROW, UNDER_LABEL }

/** The hosts a snippet can run on. The chosen one is always in sight: Run uses it. */
@Composable
private fun HostChoice(
    hosts: List<TermixHost>,
    host: TermixHost?,
    onSelectHost: (Long) -> Unit,
    lines: HostLines,
) {
    val row = rememberKeepInSight()
    val label: @Composable () -> Unit = {
        Text(
            if (hosts.isEmpty()) "No hosts to run on" else "Runs on",
            style = MaterialTheme.typography.bodyMedium,
            color = HelixTextSecondary,
        )
    }
    val chips: @Composable () -> Unit = {
        hosts.forEach { choice ->
            val chosen = choice.id == host?.id
            HelixFilterChip(
                selected = chosen,
                onClick = { onSelectHost(choice.id) },
                label = { Text(choice.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1) },
                modifier = (if (chosen) row.child else Modifier).heightIn(min = DockTouchTarget),
            )
        }
    }
    val scrolling: @Composable () -> Unit = {
        Row(Modifier.horizontalScroll(row.scroll), horizontalArrangement = Arrangement.spacedBy(12.dp)) { chips() }
    }
    when (lines) {
        HostLines.ONE_ROW -> Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            label()
            scrolling()
        }
        HostLines.UNDER_LABEL -> Column {
            label()
            scrolling()
        }
        HostLines.WRAPPED -> FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            label()
            chips()
        }
    }
}
