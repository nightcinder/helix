package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.LiveHostMetrics
import org.junit.Assert.assertEquals
import org.junit.Test

class MetricHistoryTest {

    private fun sample(cpu: Int) = mapOf(1L to LiveHostMetrics(hostId = 1L, cpuPercent = cpu.toDouble()))

    private fun historyOf(samples: Iterable<Int>) =
        samples.fold(emptyMap<Long, List<LiveHostMetrics>>()) { history, cpu -> metricHistory(history, sample(cpu)) }

    @Test
    fun `a sample that arrives again is not a new point`() {
        assertEquals(listOf(10.0, 20.0), historyOf(listOf(10, 10, 20, 20)).getValue(1L).map { it.cpuPercent })
    }

    @Test
    fun `old samples fall off the graph`() {
        val history = historyOf(0 until METRIC_HISTORY + 5).getValue(1L)
        assertEquals(METRIC_HISTORY, history.size)
        assertEquals(5.0, history.first().cpuPercent)
    }

    @Test
    fun `a host that is gone keeps no history`() {
        assertEquals(emptyMap<Long, List<LiveHostMetrics>>(), metricHistory(historyOf(listOf(10)), emptyMap()))
    }
}
