package com.onyxlens.helix.terminal

import com.onyxlens.helix.core.model.TerminalConnectionState
import com.onyxlens.helix.core.model.TerminalSessionConfig
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.core.terminal.TerminalTransport
import com.onyxlens.helix.ui.terminal.buildTerminalAnnotatedString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.measureNanoTime

/**
 * Reproducible JVM benchmark over the VT100 parser, snapshot publishing, and
 * AnnotatedString construction for large terminal output bursts.
 */
class TerminalPipelineBenchmarkTest {

    @Test
    fun benchmark_yes10Mb_and_mixedAnsi2Mb() {
        val yesChunks = buildYesChunks(totalBytes = TEN_MIB_BYTES, chunkSize = CHUNK_SIZE_BYTES)
        val ansiChunks = buildMixedAnsiChunks(totalBytes = TWO_MIB_BYTES, chunkSize = ANSI_CHUNK_BYTES)

        // Warmup JIT
        runBufferWriteBenchmark(yesChunks.take(WARMUP_CHUNKS), publishEvery = 8)
        runBufferWriteBenchmark(ansiChunks.take(WARMUP_CHUNKS), publishEvery = 8)

        val yesParseNs = measureNanoTime {
            val buf = runBufferWriteBenchmark(yesChunks, publishEvery = 64)
            assertEquals("y", buf.getLineText(0))
        }
        val ansiParseNs = measureNanoTime {
            val buf = runBufferWriteBenchmark(ansiChunks, publishEvery = 32)
            assertTrue(buf.getVisibleText().isNotEmpty())
        }

        val sampleSnapshot = buildRichScrollbackSnapshot()
        // Warmup AnnotatedString builder
        repeat(WARMUP_ITERATIONS) {
            buildTerminalAnnotatedString(sampleSnapshot, isAlternateScreen = false, showCursor = true)
        }
        val uiBuildNs = measureNanoTime {
            repeat(UI_FRAMES_SAMPLE) {
                val annotated = buildTerminalAnnotatedString(
                    snapshot = sampleSnapshot,
                    isAlternateScreen = false,
                    showCursor = true,
                )
                assertTrue(annotated.isNotEmpty())
            }
        }

        val yesMs = yesParseNs / NS_PER_MS
        val yesMbPerSec = (TEN_MIB_BYTES / BYTES_PER_MIB) / (yesParseNs / NS_PER_SEC)
        val ansiMs = ansiParseNs / NS_PER_MS
        val ansiMbPerSec = (TWO_MIB_BYTES / BYTES_PER_MIB) / (ansiParseNs / NS_PER_SEC)
        val uiPerFrameMs = (uiBuildNs / NS_PER_MS) / UI_FRAMES_SAMPLE

        println(
            "BENCHMARK_RESULT yes_10mb_ms=${"%.2f".format(yesMs)} " +
                "yes_mb_s=${"%.2f".format(yesMbPerSec)} " +
                "ansi_2mb_ms=${"%.2f".format(ansiMs)} " +
                "ansi_mb_s=${"%.2f".format(ansiMbPerSec)} " +
                "ui_annotated_ms_per_frame=${"%.3f".format(uiPerFrameMs)}",
        )

        assertTrue("Expected positive throughput", yesMbPerSec > 0.0)
        assertTrue("Expected positive ANSI throughput", ansiMbPerSec > 0.0)
    }

    @Test
    fun benchmark_endToEndBurstThroughRegistry() = runBlocking {
        val yesChunks = buildYesChunks(totalBytes = TEN_MIB_BYTES, chunkSize = CHUNK_SIZE_BYTES)
        val transport = BurstTerminalTransport()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val registry = TerminalBufferRegistry(defaultScope = scope)
        registry.attach(transport, scope)

        val snapshotCount = AtomicInteger(0)
        val uiTotalUs = AtomicInteger(0)
        val renderedEndMarker = AtomicBoolean(false)
        val collectorJob = launch(Dispatchers.Default) {
            registry.snapshots.collect { snaps ->
                val snap = snaps[TAB_ID] ?: return@collect
                snapshotCount.incrementAndGet()
                val elapsedUs = (
                    measureNanoTime {
                        buildTerminalAnnotatedString(snap, isAlternateScreen = false, showCursor = true)
                    } / NS_PER_US
                    ).toInt()
                uiTotalUs.addAndGet(elapsedUs)
                if (snap.visibleText.contains(END_MARKER_TEXT)) {
                    renderedEndMarker.set(true)
                }
            }
        }

        val wallNs = measureNanoTime {
            for (chunk in yesChunks) {
                transport.emitOutput(TAB_ID, chunk)
            }
            transport.emitOutput(TAB_ID, END_MARKER)
            // Wait until the entire 10 MiB burst + trailing marker are processed, published, and rendered.
            val deadlineNs = System.nanoTime() + MAX_WAIT_NS
            while (System.nanoTime() < deadlineNs && !renderedEndMarker.get()) {
                delay(POLL_MS)
            }
        }

        // Measure isolated keystroke echo latency after idle
        delay(50)
        val echoLatencyNs = measureNanoTime {
            transport.emitOutput(TAB_ID, "k")
            val deadlineNs = System.nanoTime() + MAX_WAIT_NS
            while (System.nanoTime() < deadlineNs) {
                val snap = registry.snapshots.value[TAB_ID]
                if (snap != null && snap.visibleText.contains("${END_MARKER_TEXT}\nk")) {
                    break
                }
                delay(1)
            }
        }

        val finalSnap = registry.snapshots.value[TAB_ID]
        assertEquals(EXPECTED_SCROLLBACK, finalSnap?.scrollback?.size)
        assertTrue(finalSnap?.visibleText?.contains(END_MARKER_TEXT) == true)
        println(
            "BENCHMARK_E2E yes_10mb_wall_ms=${"%.2f".format(wallNs / NS_PER_MS)} " +
                "snapshots_published=${snapshotCount.get()} " +
                "ui_build_total_ms=${"%.2f".format(uiTotalUs.get() / US_PER_MS)} " +
                "isolated_echo_ms=${"%.2f".format(echoLatencyNs / NS_PER_MS)}",
        )

        collectorJob.cancel()
        scope.cancel()
    }

    private fun runBufferWriteBenchmark(chunks: List<String>, publishEvery: Int): Vt100ScreenBuffer {
        val buffer = Vt100ScreenBuffer(initialCols = COLS, initialRows = ROWS, maxScrollbackLines = EXPECTED_SCROLLBACK)
        for (i in chunks.indices) {
            buffer.writeWithoutPublishing(chunks[i])
            if ((i + 1) % publishEvery == 0) {
                buffer.publishSnapshot()
            }
        }
        buffer.publishSnapshot()
        return buffer
    }

    private fun buildRichScrollbackSnapshot(): TerminalScreenSnapshot {
        val buffer = Vt100ScreenBuffer(initialCols = COLS, initialRows = ROWS, maxScrollbackLines = EXPECTED_SCROLLBACK)
        val line = "\u001B[38;2;96;165;250m[INFO]\u001B[0m \u001B[1;32mhost-01\u001B[0m: " +
            "task=sync elapsed=\u001B[33m12.4ms\u001B[0m status=\u001B[42;30m OK \u001B[0m " +
            "│ metric=98.7%\r\n"
        val sb = StringBuilder(line.length * 600)
        repeat(600) { sb.append(line) }
        buffer.write(sb.toString())
        return buffer.snapshot.value
    }

    private fun buildYesChunks(totalBytes: Int, chunkSize: Int): List<String> {
        val unit = "y\r\n"
        val sb = StringBuilder(totalBytes + unit.length)
        while (sb.length < totalBytes) {
            sb.append(unit)
        }
        val full = sb.substring(0, totalBytes)
        val chunks = ArrayList<String>((full.length / chunkSize) + 1)
        var offset = 0
        while (offset < full.length) {
            val end = (offset + chunkSize).coerceAtMost(full.length)
            chunks.add(full.substring(offset, end))
            offset = end
        }
        return chunks
    }

    private fun buildMixedAnsiChunks(totalBytes: Int, chunkSize: Int): List<String> {
        val sampleLines = listOf(
            "\u001B[1;36m├── \u001B[0m\u001B[38;5;214mapp/src/main/Terminal.kt\u001B[0m: compiled OK\r\n",
            "\u001B[38;2;16;185;129m[PASS]\u001B[0m 42 tests passed in \u001B[1m1.23s\u001B[0m\r\n",
            "\u001B[31m[WARN]\u001B[0m retry=1/3\u001B[K\r\n",
            "plain ascii log line 0123456789 abcdefghijklmnopqrstuvwxyz\r\n",
        )
        val sb = StringBuilder(totalBytes + 256)
        var idx = 0
        while (sb.length < totalBytes) {
            sb.append(sampleLines[idx % sampleLines.size])
            idx++
        }
        val full = sb.substring(0, totalBytes)
        val chunks = ArrayList<String>((full.length / chunkSize) + 1)
        var offset = 0
        while (offset < full.length) {
            val end = (offset + chunkSize).coerceAtMost(full.length)
            chunks.add(full.substring(offset, end))
            offset = end
        }
        return chunks
    }

    private class BurstTerminalTransport : TerminalTransport {
        private val _events = MutableSharedFlow<TerminalEvent>(
            replay = 0,
            extraBufferCapacity = 4096,
            onBufferOverflow = BufferOverflow.SUSPEND,
        )
        override val events: Flow<TerminalEvent> = _events.asSharedFlow()

        suspend fun emitOutput(tabId: String, data: String) {
            _events.emit(TerminalEvent.Output(tabId, data))
        }

        override suspend fun connect(config: TerminalSessionConfig) {
            _events.emit(TerminalEvent.StateChanged(config.tabId, TerminalConnectionState.Connected))
        }

        override suspend fun sendInput(tabId: String, data: String) = Unit
        override suspend fun resize(tabId: String, cols: Int, rows: Int) = Unit
        override suspend fun attachTmux(tabId: String, session: String) = Unit
        override suspend fun detachTmux(tabId: String) = Unit
        override suspend fun disconnect(tabId: String) = Unit
    }

    private companion object {
        const val TAB_ID = "bench-tab"
        const val END_MARKER_TEXT = "HELIX_BENCH_DONE"
        const val END_MARKER = "$END_MARKER_TEXT\r\n"
        const val COLS = 80
        const val ROWS = 24
        const val EXPECTED_SCROLLBACK = 500
        const val TEN_MIB_BYTES = 10 * 1024 * 1024
        const val TWO_MIB_BYTES = 2 * 1024 * 1024
        const val CHUNK_SIZE_BYTES = 4096
        const val ANSI_CHUNK_BYTES = 1024
        const val WARMUP_CHUNKS = 32
        const val WARMUP_ITERATIONS = 10
        const val UI_FRAMES_SAMPLE = 60
        const val POLL_MS = 5L
        const val MAX_WAIT_NS = 10_000_000_000L
        const val NS_PER_MS = 1_000_000.0
        const val NS_PER_US = 1_000L
        const val US_PER_MS = 1_000.0
        const val NS_PER_SEC = 1_000_000_000.0
        const val BYTES_PER_MIB = 1024.0 * 1024.0
    }
}
