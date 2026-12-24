package com.onyxlens.helix.ui.workspace

import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.ui.state.ActionPhase
import com.onyxlens.helix.ui.state.RowAction
import com.onyxlens.helix.ui.state.RowVerb

internal const val STANDALONE = "Standalone containers"

/** Compose stacks, then the containers that belong to none. */
internal fun stackGroups(stacks: List<DockerStack>, containers: List<DockerContainer>): List<DockerStack> {
    val loose = containers.filter { it.stackName.isNullOrBlank() }
    return if (loose.isEmpty()) stacks else stacks + DockerStack(name = STANDALONE, containers = loose)
}

internal fun DockerStack.isStandalone(): Boolean = name == STANDALONE

internal fun DockerStack.runningCount(): Int =
    if (containers.isEmpty()) runningCount else containers.count { it.isRunning }

private fun DockerStack.totalCount(): Int = if (containers.isEmpty()) serviceCount else containers.size

internal fun DockerStack.allDown(): Boolean = runningCount() == 0

internal fun stackLine(stack: DockerStack): Line {
    val total = stack.totalCount()
    val stopped = total - stack.runningCount()
    return when {
        total == 0 -> Line("Empty")
        stopped > 0 -> Line("$stopped stopped", Tone.WARNING)
        else -> Line("$total running")
    }
}

/** The name of a container and, while something happens to it, what that is. */
internal fun containerLine(container: DockerContainer, action: RowAction?): Line {
    val name = container.displayName
    val rest = Line(name, if (container.isRunning) Tone.NORMAL else Tone.WARNING)
    return when (action?.phase) {
        null -> rest
        ActionPhase.BUSY -> rest.copy(text = "$name, ${action.verb.busy}")
        ActionPhase.DONE -> if (container.isRunning) Line("$name, ${action.verb.done}") else rest
        // The row says it below the name, where there is room.
        ActionPhase.UNSEEN -> rest
        ActionPhase.FAILED -> Line("$name ${action.verb.failed}", Tone.ERROR)
    }
}

/** It may have crashed at once, or Helix could not read the containers again. */
internal fun unseenLine(container: DockerContainer, action: RowAction): Line {
    val what = if (action.verb == RowVerb.RESTART) "restart" else "start"
    return Line("${container.displayName} is not seen running after the $what", Tone.WARNING)
}

/** The label of a stack button: what it does, or what it is doing. */
internal fun stackButtonLabel(verb: RowVerb, action: RowAction?): String {
    val own = action?.takeIf { it.verb == verb }
    return when (own?.phase) {
        ActionPhase.BUSY -> own.verb.busy.replaceFirstChar { it.uppercase() }
        ActionPhase.DONE -> if (verb == RowVerb.PULL) "Up to date" else verb.label()
        else -> verb.label()
    }
}

private fun RowVerb.label(): String = when (this) {
    RowVerb.START -> "Start"
    RowVerb.STOP -> "Stop"
    RowVerb.RESTART -> "Restart"
    RowVerb.PULL -> "Pull"
    RowVerb.TAKE_DOWN -> "Take down"
    RowVerb.APPLY -> "Apply"
}
