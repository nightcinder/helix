package com.onyxlens.helix.terminal

import android.os.Looper
import android.view.Choreographer
import com.onyxlens.helix.core.terminal.TerminalEvent
import com.onyxlens.helix.core.terminal.TerminalTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume

/**
 * Schedules coalesced UI snapshot publication on the next display frame.
 */
fun interface TerminalFrameScheduler {
    suspend fun awaitNextFrame()
}

internal object ChoreographerTerminalFrameScheduler : TerminalFrameScheduler {
    private const val FALLBACK_FRAME_INTERVAL_MS = 16L
    private const val CHOREOGRAPHER_TIMEOUT_MS = 50L

    override suspend fun awaitNextFrame() {
        val mainLooper = try {
            Looper.getMainLooper()
        } catch (_: Throwable) {
            null
        }
        if (mainLooper == null) {
            delay(FALLBACK_FRAME_INTERVAL_MS)
            return
        }
        val completed = withTimeoutOrNull(CHOREOGRAPHER_TIMEOUT_MS) {
            withContext(Dispatchers.Main.immediate) {
                val choreographer = try {
                    Choreographer.getInstance()
                } catch (_: Throwable) {
                    null
                }
                if (choreographer == null) {
                    delay(FALLBACK_FRAME_INTERVAL_MS)
                } else {
                    suspendCancellableCoroutine { cont ->
                        val callback = Choreographer.FrameCallback {
                            if (cont.isActive) cont.resume(Unit)
                        }
                        choreographer.postFrameCallback(callback)
                        cont.invokeOnCancellation {
                            choreographer.removeFrameCallback(callback)
                        }
                    }
                }
            }
        }
        if (completed == null) {
            // Choreographer did not fire within timeout (e.g. backgrounded window); yield once.
            delay(FALLBACK_FRAME_INTERVAL_MS)
        }
    }
}

/**
 * Holds the per-tab [Vt100ScreenBuffer]s so every window (main + detached panels) shows the same
 * terminal state.
 *
 * Output parsing is confined to a single sequential worker on [defaultScope] (by default
 * [Dispatchers.Default]) fed by an unbounded [Channel] so bytes are never dropped or reordered
 * and [Vt100ScreenBuffer] never contends on locks during bursts. Snapshots are coalesced and
 * published at most once per display frame via [frameScheduler], while isolated updates after idle
 * publish immediately on the leading edge so keystroke echoes are never delayed by batching.
 */
class TerminalBufferRegistry(
    private val defaultScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val frameScheduler: TerminalFrameScheduler = ChoreographerTerminalFrameScheduler,
) {
    private sealed interface BufferCommand {
        data class WriteText(val tabId: String, val data: String) : BufferCommand
        data class WriteBytes(val tabId: String, val bytes: ByteArray) : BufferCommand
        data class Resize(val tabId: String, val cols: Int, val rows: Int) : BufferCommand
        data class Remove(val tabId: String) : BufferCommand
        object FrameTick : BufferCommand
        object PublishNow : BufferCommand
    }

    internal val backgroundContext: CoroutineContext
        get() = defaultScope.coroutineContext

    private val buffers = ConcurrentHashMap<String, Vt100ScreenBuffer>()
    private val dirtyTabs = LinkedHashSet<String>()
    private var frameGateActive = false
    private val commandChannel = Channel<BufferCommand>(Channel.UNLIMITED)
    private val attachedTransports: MutableSet<TerminalTransport> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val _snapshots = MutableStateFlow<Map<String, TerminalScreenSnapshot>>(emptyMap())
    val snapshots: StateFlow<Map<String, TerminalScreenSnapshot>> = _snapshots.asStateFlow()

    init {
        startWorker()
    }

    fun bufferFor(tabId: String): Vt100ScreenBuffer =
        buffers.getOrPut(tabId) { Vt100ScreenBuffer() }

    /** Full scrollback text, computed on demand only (O(scrollback)). */
    fun fullText(tabId: String): String {
        val buffer = buffers[tabId] ?: return ""
        return buffer.getFullTextWithScrollback().ifBlank { buffer.getVisibleText() }
    }

    /** Idempotent per transport: the first caller starts the single collector. */
    fun attach(transport: TerminalTransport, scope: CoroutineScope = defaultScope) {
        if (!attachedTransports.add(transport)) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            transport.events.collect { event ->
                if (event is TerminalEvent.Output) {
                    commandChannel.trySend(BufferCommand.WriteText(event.tabId, event.data))
                }
            }
        }
    }

    /** Enqueues raw UTF-8 bytes for background decoding and parsing in FIFO order. */
    fun enqueueBytes(tabId: String, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        commandChannel.trySend(BufferCommand.WriteBytes(tabId, bytes))
    }

    /** Publishes snapshots for tabs written since the last publish. */
    fun publishDirty() {
        commandChannel.trySend(BufferCommand.PublishNow)
    }

    fun resize(tabId: String, cols: Int, rows: Int) {
        commandChannel.trySend(BufferCommand.Resize(tabId, cols, rows))
    }

    fun remove(tabId: String) {
        commandChannel.trySend(BufferCommand.Remove(tabId))
    }

    private fun startWorker() {
        defaultScope.launch {
            while (true) {
                val first = commandChannel.receive()
                var frameTickReceived = processCommand(first)
                var forcePublish = first is BufferCommand.PublishNow
                var drained = 1
                while (drained < MAX_BATCH_COMMANDS) {
                    val next = commandChannel.tryReceive().getOrNull() ?: break
                    drained++
                    if (processCommand(next)) {
                        frameTickReceived = true
                    }
                    if (next is BufferCommand.PublishNow) {
                        forcePublish = true
                    }
                }
                if (frameTickReceived) {
                    frameGateActive = false
                }
                if (dirtyTabs.isNotEmpty() && (!frameGateActive || forcePublish)) {
                    publishDirtyInternal()
                    if (!frameGateActive) {
                        frameGateActive = true
                        launchFrameTick()
                    }
                }
            }
        }
    }

    /** Returns true if [command] was a [BufferCommand.FrameTick]. */
    private fun processCommand(command: BufferCommand): Boolean = when (command) {
        is BufferCommand.WriteText -> {
            bufferFor(command.tabId).writeWithoutPublishing(command.data)
            dirtyTabs.add(command.tabId)
            false
        }
        is BufferCommand.WriteBytes -> {
            bufferFor(command.tabId).writeWithoutPublishingBytes(command.bytes)
            dirtyTabs.add(command.tabId)
            false
        }
        is BufferCommand.Resize -> {
            val buffer = buffers[command.tabId]
            if (buffer != null) {
                buffer.resize(command.cols, command.rows)
                _snapshots.update { it + (command.tabId to buffer.snapshot.value) }
            }
            false
        }
        is BufferCommand.Remove -> {
            buffers.remove(command.tabId)
            dirtyTabs.remove(command.tabId)
            _snapshots.update { it - command.tabId }
            false
        }
        BufferCommand.FrameTick -> true
        BufferCommand.PublishNow -> false
    }

    private fun launchFrameTick() {
        defaultScope.launch {
            try {
                frameScheduler.awaitNextFrame()
            } finally {
                commandChannel.trySend(BufferCommand.FrameTick)
            }
        }
    }

    private fun publishDirtyInternal() {
        if (dirtyTabs.isEmpty()) return
        val updates = HashMap<String, TerminalScreenSnapshot>(dirtyTabs.size)
        for (tabId in dirtyTabs) {
            val buffer = buffers[tabId] ?: continue
            buffer.publishSnapshot()
            updates[tabId] = buffer.snapshot.value
        }
        dirtyTabs.clear()
        if (updates.isNotEmpty()) {
            _snapshots.update { it + updates }
        }
    }

    companion object {
        const val PUBLISH_INTERVAL_MS = 16L
        private const val MAX_BATCH_COMMANDS = 4096

        val shared = TerminalBufferRegistry()
    }
}
