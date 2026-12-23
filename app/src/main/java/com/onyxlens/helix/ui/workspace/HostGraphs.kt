@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.workspace

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.LiveHostMetrics
import com.onyxlens.helix.ui.state.METRIC_HISTORY
import com.onyxlens.helix.ui.theme.HelixAction
import com.onyxlens.helix.ui.theme.HelixError
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.HelixTextSecondary

private const val BUSIEST = 5
private const val FULL_PERCENT = 100.0

internal fun LazyListScope.metrics(now: LiveHostMetrics?, history: List<LiveHostMetrics>, answered: Boolean) {
    if (now == null) {
        item(key = "metrics-empty") {
            Quiet(if (answered) "This host sent no numbers." else "Waiting for the first numbers from this host.")
        }
        return
    }
    item(key = "graphs") {
        Column(modifier = Modifier.fillMaxWidth().tile().padding(horizontal = 16.dp, vertical = 4.dp)) {
            PercentGraph("CPU", history.map { it.cpuPercent })
            PercentGraph("Memory", history.map { it.memoryPercent })
            PercentGraph("Disk", history.map { it.diskPercent })
            if (now.gpus.isNotEmpty()) {
                PercentGraph("Graphics", history.map { it.gpus.firstOrNull()?.utilizationPercent })
            }
            NetworkGraph(now, history)
        }
    }
    val busiest = now.topProcesses.sortedByDescending { it.cpuPercent ?: 0.0 }.take(BUSIEST)
    if (busiest.isEmpty()) return
    item(key = "busiest-title") { Quiet("Busiest right now") }
    item(key = "busiest") {
        Column(modifier = Modifier.fillMaxWidth().tile()) {
            busiest.forEach { process ->
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        process.name.ifBlank { process.command ?: "Unnamed process" },
                        style = MaterialTheme.typography.bodyLarge,
                        color = HelixText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ProcessShare(process.cpuPercent, "CPU", 72.dp)
                    ProcessShare(process.memoryPercent, "memory", 96.dp)
                }
            }
        }
    }
}

@Composable
private fun ProcessShare(value: Double?, label: String, width: Dp) {
    Text(
        value?.let { "${percent(it)} $label" }.orEmpty(),
        style = MaterialTheme.typography.bodyMedium,
        color = HelixTextSecondary,
        textAlign = TextAlign.End,
        maxLines = 1,
        modifier = Modifier.width(width),
    )
}

@Composable
private fun PercentGraph(label: String, values: List<Double?>) {
    val now = values.lastOrNull()
    val high = now != null && now > HIGH_PERCENT
    Graph(
        label = label,
        value = now?.let(::percent) ?: "No data",
        values = values.map { it?.div(FULL_PERCENT) },
        color = if (high) HelixError else HelixAction,
    )
}

@Composable
private fun NetworkGraph(now: LiveHostMetrics, history: List<LiveHostMetrics>) {
    val totals = history.map { sample ->
        val parts = listOfNotNull(sample.networkRxBytesPerSec, sample.networkTxBytesPerSec)
        if (parts.isEmpty()) null else parts.sum().toDouble()
    }
    // Traffic has no upper limit to measure against, so the busiest moment on the graph is the top.
    val top = totals.filterNotNull().maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
    val text = listOfNotNull(
        rateLabel(now.networkRxBytesPerSec)?.let { "$it in" },
        rateLabel(now.networkTxBytesPerSec)?.let { "$it out" },
    ).joinToString(", ").ifEmpty { "No data" }
    Graph("Network", text, totals.map { it?.div(top) }, HelixAction)
}

/** [values] run from 0 to 1, oldest first. The newest sits at the right edge, so a short history grows from there. */
@Composable
private fun Graph(label: String, value: String, values: List<Double?>, color: Color) {
    Column(
        modifier = Modifier.fillMaxWidth().height(88.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Quiet(label)
            Quiet(value)
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(48.dp)) {
            val stroke = 2.dp.toPx()
            val step = size.width / (METRIC_HISTORY - 1)
            val points = values.mapIndexedNotNull { index, share ->
                share?.let {
                    val y = (size.height - stroke) * (1f - it.coerceIn(0.0, 1.0).toFloat()) + stroke / 2
                    Offset(size.width - (values.lastIndex - index) * step, y)
                }
            }
            if (points.isEmpty()) return@Canvas
            if (points.size == 1) {
                drawCircle(color, radius = stroke, center = points.single().copy(x = size.width - stroke))
                return@Canvas
            }
            val path = Path().apply {
                moveTo(points.first().x, points.first().y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
