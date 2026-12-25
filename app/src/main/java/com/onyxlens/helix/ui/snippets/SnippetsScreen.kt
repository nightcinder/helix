@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.snippets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.SnippetExecutionResult
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.parts.aboveKeyboard
import com.onyxlens.helix.ui.state.SnippetRun
import com.onyxlens.helix.ui.state.SnippetsState
import com.onyxlens.helix.ui.theme.CornerLarge
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTile
import com.onyxlens.helix.ui.theme.helixItem
import com.onyxlens.helix.ui.theme.helixItemColors

/** A page lower than this, as on a phone in landscape, has room for one row of controls. */
private val LowHeight = 320.dp
private val OutputHeight = 200.dp

internal fun matchingSnippets(snippets: List<TermixSnippet>, query: String): List<TermixSnippet> {
    val wanted = query.trim()
    return snippets.filter { snippet ->
        val texts = listOfNotNull(snippet.name, snippet.command, snippet.description) + snippet.tags
        texts.any { it.contains(wanted, ignoreCase = true) }
    }
}

/** Find a snippet, pick the host it runs on, run it, read what it said. It begins with [firstHostId]. */
@Suppress("LongParameterList")
@Composable
fun SnippetsScreen(
    state: SnippetsState,
    snippets: List<TermixSnippet>,
    hosts: List<TermixHost>,
    firstHostId: Long?,
    run: SnippetRun,
    onExecuteSnippet: (Long, Long) -> Unit,
    modifier: Modifier = Modifier,
    onDismissOutput: (() -> Unit)? = null,
) {
    // The state is gone when Android ends the app in the background. The page then still knows its host.
    var savedHostId by rememberSaveable { mutableStateOf<Long?>(null) }
    SideEffect {
        state.beginWith(savedHostId ?: firstHostId)
        savedHostId = state.hostId
    }
    val query = state.query
    // A chosen host that is gone is not replaced by another one: Run then asks.
    val host = hosts.firstOrNull { it.id == state.hostId }
    val question = hostQuestion(snippets.takeIf { host == null }.orEmpty(), state.asksHostFor)
    val matching = remember(snippets, query) { matchingSnippets(snippets, query) }
    val running = run as? SnippetRun.Running
    val result: (@Composable () -> Unit)? = when (run) {
        is SnippetRun.Answered, is SnippetRun.Failed -> {
            { SnippetResult(run, snippets, hosts, onDismissOutput) }
        }
        SnippetRun.Idle, is SnippetRun.Running -> null
    }
    // Read outside of aboveKeyboard: a layout that changes while the keyboard opens would close it again.
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val low = maxHeight < LowHeight
        val width = maxWidth
        val space = if (low) Modifier.padding(16.dp, 4.dp) else Modifier.aboveKeyboard().padding(16.dp)
        Column(modifier = Modifier.fillMaxSize().then(space), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SnippetControls(state, hosts, host, width, low)
            SnippetList(
                snippets = matching,
                nothing = if (snippets.isEmpty()) "No snippets in Termix" else "No snippet matches ${query.trim()}",
                question = question,
                // A low page has no room for a result under the list.
                first = result.takeIf { low },
                news = question ?: run.takeIf { low && (it is SnippetRun.Answered || it is SnippetRun.Failed) },
                modifier = Modifier.weight(1f),
            ) { snippet ->
                SnippetItemRow(
                    snippet = snippet,
                    enabled = running == null && hosts.isNotEmpty(),
                    running = running?.snippetId == snippet.id,
                    onExecute = {
                        state.run(snippet.id, host?.id, onExecuteSnippet)
                    },
                )
            }
            if (!low) result?.invoke()
        }
    }
}

private fun hostQuestion(snippets: List<TermixSnippet>, asksFor: Long?): String? =
    snippets.firstOrNull { it.id == asksFor }?.let { "Choose a host for ${it.name}" }

/** Runs it on the host that is in sight, or asks for one. */
private fun SnippetsState.run(
    snippetId: Long,
    hostId: Long?,
    execute: (Long, Long) -> Unit,
) {
    if (hostId == null) {
        askHostFor(snippetId)
    } else {
        clearQuestion()
        execute(snippetId, hostId)
    }
}

@Composable
private fun SnippetList(
    snippets: List<TermixSnippet>,
    nothing: String,
    question: String?,
    first: (@Composable () -> Unit)?,
    news: Any?,
    modifier: Modifier,
    row: @Composable (TermixSnippet) -> Unit,
) {
    val scroll = rememberLazyListState()
    // The list keeps the row that was on top, and a result would come in above it, out of sight.
    LaunchedEffect(news) { if (news != null) scroll.scrollToItem(0) }
    LazyColumn(modifier = modifier, state = scroll, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (question != null) {
            item(key = "question") {
                Text(
                    question,
                    style = MaterialTheme.typography.bodyLarge,
                    color = HelixText,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        if (first != null) item(key = "result") { first() }
        if (snippets.isEmpty()) {
            item(key = "nothing") {
                Text(nothing, style = MaterialTheme.typography.bodyLarge, color = HelixTextSecondary)
            }
        }
        items(snippets, key = { it.id }) { row(it) }
    }
}

@Composable
private fun SnippetItemRow(snippet: TermixSnippet, enabled: Boolean, running: Boolean, onExecute: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .helixItem(helixItemColors(false, idleContainer = HelixTile), RoundedCornerShape(CornerLarge))
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(snippet.name, style = MaterialTheme.typography.bodyLarge, color = HelixText)
            snippet.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = HelixTextSecondary)
            }
            Text(
                snippet.command,
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = HelixTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HelixButton(
            "Run",
            onClick = onExecute,
            variant = HelixButtonVariant.Secondary,
            enabled = enabled || running,
            pending = running,
        )
    }
}

/** How a run ended, and where. Termix does not always send a code, and then none is shown. */
internal fun snippetResultTitle(result: SnippetExecutionResult, name: String?, host: String?): String {
    val what = name ?: "Snippet"
    val where = host?.let { " on $it" }.orEmpty()
    val code = result.exitCode?.let { ", exit code $it" }.orEmpty()
    return if (result.success) "$what finished$where" else "$what failed$where$code"
}

internal fun snippetResultTitle(
    result: SnippetExecutionResult,
    snippets: List<TermixSnippet>,
    hosts: List<TermixHost>,
): String = snippetResultTitle(
    result,
    name = snippets.firstOrNull { it.id == result.snippetId }?.name,
    host = hosts.firstOrNull { it.id == result.hostId }?.displayName,
)

@Composable
private fun SnippetResult(
    run: SnippetRun,
    snippets: List<TermixSnippet>,
    hosts: List<TermixHost>,
    onDismiss: (() -> Unit)?,
) {
    when (run) {
        is SnippetRun.Failed -> SnippetFailure(run.reason, onDismiss)
        is SnippetRun.Answered -> SnippetOutput(
            run.result,
            snippetResultTitle(run.result, snippets, hosts),
            onDismiss,
        )
        SnippetRun.Idle, is SnippetRun.Running -> Unit
    }
}

/** Why a snippet gave no answer. */
@Composable
internal fun SnippetFailure(reason: String, onDismiss: (() -> Unit)?, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            reason,
            style = MaterialTheme.typography.bodyLarge,
            color = HelixError,
            modifier = Modifier.weight(1f),
        )
        onDismiss?.let {
            IconButton(onClick = it, modifier = Modifier.size(DockTouchTarget)) {
                Icon(
                    HelixIcons.Close,
                    contentDescription = "Dismiss snippet error",
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** What a snippet said, all of it, scrollable. [onDismiss] is null where the output stays. */
@Composable
internal fun SnippetOutput(
    result: SnippetExecutionResult,
    title: String,
    onDismiss: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CornerLarge))
            .background(HelixTile)
            .padding(start = 16.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (result.success) HelixText else HelixError,
                modifier = Modifier.weight(1f).padding(vertical = 12.dp),
            )
            onDismiss?.let {
                IconButton(onClick = it, modifier = Modifier.size(DockTouchTarget)) {
                    Icon(
                        HelixIcons.Close,
                        contentDescription = "Dismiss snippet output",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        Box(modifier = Modifier.heightIn(max = OutputHeight).verticalScroll(rememberScrollState())) {
            Text(
                result.combinedOutput.ifBlank { "No output" },
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = HelixText,
                modifier = Modifier.padding(end = 16.dp),
            )
        }
    }
}
