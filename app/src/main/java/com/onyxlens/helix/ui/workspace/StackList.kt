@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.state.ActionPhase
import com.onyxlens.helix.ui.state.RowAction
import com.onyxlens.helix.ui.state.RowKey
import com.onyxlens.helix.ui.state.RowVerb
import com.onyxlens.helix.ui.state.WorkspaceUiState
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.CornerMedium
import com.onyxlens.helix.ui.theme.HelixControl
import com.onyxlens.helix.ui.theme.HelixDivider
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary
import com.onyxlens.helix.ui.theme.HelixTextStrong
import com.onyxlens.helix.ui.theme.HelixWarning
import com.onyxlens.helix.ui.theme.rememberReducedMotion

private const val OPEN_ANGLE = 90f

private fun Tone.color(normal: Color): Color = when (this) {
    Tone.NORMAL -> normal
    Tone.WARNING -> HelixWarning
    Tone.ERROR -> HelixError
}

internal fun LazyListScope.stacks(
    host: TermixHost,
    groups: List<DockerStack>,
    workspace: WorkspaceUiState,
    state: HostDetailState,
    viewModel: WorkspaceViewModel,
    links: WorkspaceLinks,
) {
    // An action or a refresh can fail while the list from before still shows.
    workspace.errorMessage?.let { error -> item(key = "stacks-error") { Quiet("Could not refresh. $error", error = true) } }
    items(groups, key = { "stack-" + it.name }) { stack ->
        StackTile(
            stack = stack,
            open = state.openStack == stack.name,
            onToggle = {
                state.openStack = stack.name.takeIf { it != state.openStack }
                state.asking = null
            },
        ) {
            stack.containers.forEach { container ->
                val action = workspace.actions[RowKey(host.id, RowKey.Kind.CONTAINER, container.id)]
                ContainerRow(
                    container = container,
                    action = action,
                    question = state.asking?.takeIf { it.rowId == container.id }?.kind,
                    onAsk = { kind -> state.asking = kind?.let { RowQuestion(container.id, it) } },
                    onAction = { viewModel.performContainerAction(container.id, it) },
                    onLogs = { viewModel.viewContainerLogs(container) },
                    onConsole = { links.openConsole(host.id, host.displayName, container.id, container.displayName) },
                )
            }
            StackFooter(
                stack = stack,
                action = workspace.actions[RowKey(host.id, RowKey.Kind.STACK, stack.name)],
                asking = state.asking?.rowId == stackRowId(stack),
                onAsk = { ask -> state.asking = if (ask) RowQuestion(stackRowId(stack), RowQuestion.Kind.CONFIRM) else null },
                viewModel = viewModel,
            )
        }
    }
}

/** Container ids are hex, so a stack can never have the id of a container. */
private fun stackRowId(stack: DockerStack): String = "stack:" + stack.name

@Composable
private fun StackTile(stack: DockerStack, open: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    val reduced = rememberReducedMotion()
    val angle by animateFloatAsState(
        targetValue = if (open) OPEN_ANGLE else 0f,
        animationSpec = if (reduced) snap() else tween(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing),
        label = "chevron",
    )
    Column(modifier = Modifier.fillMaxWidth().tile()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = if (open) "Open" else "Closed" }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stack.name,
                style = MaterialTheme.typography.titleMedium,
                color = HelixText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val line = stackLine(stack)
            Text(line.text, style = MaterialTheme.typography.bodyMedium, color = line.tone.color(HelixTextSecondary))
            Icon(
                HelixIcons.ChevronRight,
                contentDescription = null,
                tint = HelixTextSecondary,
                modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = angle },
            )
        }
        AnimatedVisibility(
            visible = open,
            enter = if (reduced) {
                fadeIn(tween(HelixMotion.FAST_MS))
            } else {
                expandVertically(tween(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing)) +
                    fadeIn(tween(HelixMotion.STANDARD_MS))
            },
            exit = if (reduced) {
                fadeOut(tween(HelixMotion.FAST_MS))
            } else {
                shrinkVertically(tween(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing)) +
                    fadeOut(tween(HelixMotion.EXIT_MS))
            },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) { content() }
        }
    }
}

@Composable
private fun ContainerRow(
    container: DockerContainer,
    action: RowAction?,
    question: RowQuestion.Kind?,
    onAsk: (RowQuestion.Kind?) -> Unit,
    onAction: (DockerContainerAction) -> Unit,
    onLogs: () -> Unit,
    onConsole: () -> Unit,
) {
    val name = container.displayName
    val failed = action?.takeIf { it.phase == ActionPhase.FAILED }
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = DockTouchTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val line = containerLine(container, action)
            Text(
                line.text,
                style = MaterialTheme.typography.bodyLarge,
                color = line.tone.color(HelixTextStrong),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { if (action != null) liveRegion = LiveRegionMode.Polite },
            )
            when (question) {
                RowQuestion.Kind.ACTIONS -> {
                    RowButton("Restart", name) {
                        onAsk(null)
                        onAction(DockerContainerAction.RESTART)
                    }
                    RowButton("Stop", name, HelixError) { onAsk(RowQuestion.Kind.CONFIRM) }
                    RowIcon(HelixIcons.Close, "Close actions") { onAsk(null) }
                }
                RowQuestion.Kind.CONFIRM -> {
                    RowButton("Cancel", null) { onAsk(null) }
                    ConfirmButton("Stop", name) {
                        onAsk(null)
                        onAction(DockerContainerAction.STOP)
                    }
                }
                null -> {
                    val busy = action?.phase == ActionPhase.BUSY
                    when {
                        failed != null -> RowButton("Try again", name) { onAction(failed.verb.containerAction()) }
                        container.isRunning -> RowButton("Console", name, enabled = !busy, onClick = onConsole)
                        else -> RowButton("Start", name, enabled = !busy) { onAction(DockerContainerAction.START) }
                    }
                    RowButton("Logs", name, onClick = onLogs)
                    if (container.isRunning) {
                        RowIcon(HelixIcons.More, "More for $name", enabled = !busy) { onAsk(RowQuestion.Kind.ACTIONS) }
                    }
                }
            }
        }
        failed?.reason?.let { Reason(it) }
    }
}

private fun RowVerb.containerAction(): DockerContainerAction = when (this) {
    RowVerb.STOP, RowVerb.TAKE_DOWN -> DockerContainerAction.STOP
    RowVerb.RESTART -> DockerContainerAction.RESTART
    RowVerb.START, RowVerb.PULL -> DockerContainerAction.START
}

@Composable
private fun Reason(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = HelixTextSecondary,
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(end = 12.dp, bottom = 8.dp),
    )
}

@Composable
private fun StackFooter(
    stack: DockerStack,
    action: RowAction?,
    asking: Boolean,
    onAsk: (Boolean) -> Unit,
    viewModel: WorkspaceViewModel,
) {
    val busy = action?.phase == ActionPhase.BUSY
    Column {
        HorizontalDivider(color = HelixDivider, modifier = Modifier.padding(bottom = 4.dp))
        action?.takeIf { it.phase == ActionPhase.FAILED }?.let {
            Text(
                "${stack.name} ${it.verb.failed}",
                style = MaterialTheme.typography.bodyLarge,
                color = HelixError,
                modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            it.reason?.let { reason -> Reason(reason) }
        }
        // The buttons have their own padding, so the first one lines up with the names above it.
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = DockTouchTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (asking) {
                Text(
                    "Stops and removes its containers",
                    style = MaterialTheme.typography.bodyMedium,
                    color = HelixText,
                    modifier = Modifier.weight(1f),
                )
                RowButton("Cancel", null) { onAsk(false) }
                ConfirmButton("Take down", stack.name) {
                    onAsk(false)
                    viewModel.performStackAction(stack.name, DockerStackAction.DOWN)
                }
            } else {
                StackButtons(stack, action, busy, { onAsk(true) }, viewModel)
            }
        }
    }
}

@Composable
private fun RowScope.StackButtons(
    stack: DockerStack,
    action: RowAction?,
    busy: Boolean,
    onTakeDown: () -> Unit,
    viewModel: WorkspaceViewModel,
) {
    val start = stack.allDown()
    val verb = if (start) RowVerb.START else RowVerb.RESTART
    RowButton(stackButtonLabel(verb, action), stack.name, enabled = !busy, flushStart = true) {
        if (stack.isStandalone()) {
            // No compose file ties these together, so each one gets the action itself.
            stack.containers.forEach { viewModel.performContainerAction(it.id, verb.containerAction()) }
        } else {
            viewModel.performStackAction(stack.name, if (start) DockerStackAction.UP else DockerStackAction.RESTART)
        }
    }
    if (stack.isStandalone()) return
    RowButton(stackButtonLabel(RowVerb.PULL, action), stack.name, enabled = !busy) {
        viewModel.performStackAction(stack.name, DockerStackAction.PULL)
    }
    RowButton("Edit compose", stack.name) { viewModel.openCompose(stack.name) }
    Spacer(modifier = Modifier.weight(1f))
    RowButton(stackButtonLabel(RowVerb.TAKE_DOWN, action), stack.name, HelixError, enabled = !busy, onClick = onTakeDown)
}

/** A quiet button in a row. [of] names the row for a screen reader, which would otherwise hear "Logs" ten times. */
@Composable
private fun RowButton(
    label: String,
    of: String?,
    color: Color = HelixTextStrong,
    enabled: Boolean = true,
    flushStart: Boolean = false,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(CornerMedium),
        colors = ButtonDefaults.textButtonColors(contentColor = color, disabledContentColor = HelixTextSecondary),
        contentPadding = PaddingValues(start = if (flushStart) 0.dp else 12.dp, end = 12.dp),
        modifier = Modifier
            .heightIn(min = DockTouchTarget)
            .semantics { if (of != null) contentDescription = "$label, $of" },
    ) { Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
}

/** The one that does it, after the question. */
@Composable
private fun ConfirmButton(label: String, of: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        shape = RoundedCornerShape(CornerMedium),
        colors = ButtonDefaults.textButtonColors(containerColor = HelixControl, contentColor = HelixError),
        contentPadding = PaddingValues(horizontal = 16.dp),
        modifier = Modifier.heightIn(min = DockTouchTarget).semantics { contentDescription = "$label $of now" },
    ) { Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
}

@Composable
private fun RowIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(DockTouchTarget)) {
        Icon(icon, contentDescription = description, tint = HelixTextStrong, modifier = Modifier.size(20.dp))
    }
}
