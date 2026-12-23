package com.onyxlens.helix.ui.workspace

import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.state.ActionPhase
import com.onyxlens.helix.ui.state.EditorStatus
import com.onyxlens.helix.ui.state.RowAction
import com.onyxlens.helix.ui.state.RowVerb
import com.onyxlens.helix.ui.state.WorkspacePage
import com.onyxlens.helix.ui.tree.isStreamHost
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/** What Workspace says about hosts, stacks and files. Pure, so it is unit tested without a screen. */

internal const val STANDALONE = "Standalone containers"

/** Above this a disk, the memory or the processor is a problem. */
internal const val HIGH_PERCENT = 90.0

enum class Tone { NORMAL, WARNING, ERROR }

data class Line(val text: String, val tone: Tone = Tone.NORMAL)

/** The one fact about a host that matters most, for the rail. */
internal fun hostSummary(status: HostStatus, cpuPercent: Double?, diskPercent: Double?): String = when (status) {
    HostStatus.SLEEPING -> "Asleep"
    HostStatus.OFFLINE -> "Offline"
    HostStatus.UNKNOWN -> "Checking"
    HostStatus.ONLINE, HostStatus.DEGRADED -> when {
        diskPercent != null && diskPercent > HIGH_PERCENT -> "Disk ${percent(diskPercent)}"
        status == HostStatus.DEGRADED -> "Not healthy"
        cpuPercent != null -> "${percent(cpuPercent)} load"
        else -> "Online"
    }
}

internal fun alertSummary(open: Int): Line = if (open == 0) Line("All clear") else Line("$open open", Tone.WARNING)

internal fun percent(value: Double): String = "${value.toInt()}%"

internal fun uptimeLabel(seconds: Long?): String? = seconds?.takeIf { it > 0 }?.let { "Up ${span(it)}" }

private fun span(seconds: Long): String {
    val days = TimeUnit.SECONDS.toDays(seconds)
    val hours = TimeUnit.SECONDS.toHours(seconds)
    return when {
        days > 0 -> counted(days, "day")
        hours > 0 -> counted(hours, "hour")
        else -> counted(TimeUnit.SECONDS.toMinutes(seconds).coerceAtLeast(1), "minute")
    }
}

private fun counted(count: Long, unit: String): String = if (count == 1L) "1 $unit" else "$count ${unit}s"

/** Termix sends seconds or milliseconds, depending on the call. */
private const val FIRST_MILLIS = 100_000_000_000L
private val DAY_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)

internal fun modifiedLabel(modified: Long?, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
    if (modified == null || modified <= 0) return null
    val at = if (modified < FIRST_MILLIS) TimeUnit.SECONDS.toMillis(modified) else modified
    val ago = TimeUnit.MILLISECONDS.toSeconds(nowMs - at)
    return when {
        ago < TimeUnit.MINUTES.toSeconds(1) -> "Just now"
        ago < TimeUnit.DAYS.toSeconds(WEEK) -> "${span(ago)} ago"
        else -> DAY_MONTH.format(Instant.ofEpochMilli(at).atZone(zone))
    }
}

private const val WEEK = 7L
private const val KILO = 1000.0

internal fun rateLabel(bytesPerSecond: Long?): String? = bytesPerSecond?.let {
    when {
        it >= KILO * KILO -> String.format(Locale.US, "%.1f MB/s", it / (KILO * KILO))
        else -> "${(it / KILO).toInt()} KB/s"
    }
}

/** Windows machines are PCs to stream from; so is whatever host the build names as the stream host. */
internal fun canStreamFrom(host: TermixHost): Boolean =
    isStreamHost(host) || listOf(host.os, host.distro).any { it?.contains("windows", ignoreCase = true) == true }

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
        ActionPhase.FAILED -> Line("$name ${action.verb.failed}", Tone.ERROR)
    }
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
}

/** The words beside the buttons under an open file. */
internal fun editorLine(page: WorkspacePage.Editor): Line = when {
    page.askDiscard -> Line("Discard your changes?")
    page.readOnly -> Line("This file is too long to edit here. Only the start is shown.", Tone.WARNING)
    else -> when (val status = page.status) {
        is EditorStatus.Failed -> Line(status.message, Tone.ERROR)
        EditorStatus.Saving -> Line("Saving")
        EditorStatus.Applying -> Line("Saved. Applying it now")
        EditorStatus.Applied -> Line("Saved and applied to ${page.title}")
        EditorStatus.Saved -> Line("Saved")
        EditorStatus.Idle -> Line(if (page.dirty) "Not saved yet" else "No changes")
    }
}

internal fun parentPath(path: String): String = path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
