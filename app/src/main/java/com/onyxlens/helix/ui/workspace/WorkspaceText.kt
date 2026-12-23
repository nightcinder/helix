package com.onyxlens.helix.ui.workspace

import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.ui.tree.isStreamHost
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/** What Workspace says about hosts, stacks and files. Pure, so it is unit tested without a screen. */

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
