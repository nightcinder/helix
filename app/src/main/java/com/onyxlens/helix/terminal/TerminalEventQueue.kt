package com.onyxlens.helix.terminal

import com.onyxlens.helix.core.terminal.TerminalEvent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Hands events on in the order in which they were decided. Output always waits its turn on [dispatcher], so a slow
 * reader never holds up the socket.
 */
internal class TerminalEventQueue(scope: CoroutineScope, dispatcher: CoroutineDispatcher) {
    private class Waiting(val event: TerminalEvent, val stillWanted: () -> Boolean)

    private val shared = MutableSharedFlow<TerminalEvent>(
        replay = 0,
        extraBufferCapacity = BUFFER_CAPACITY,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    val events: Flow<TerminalEvent> = shared.asSharedFlow()

    private val queue = Channel<Waiting>(Channel.UNLIMITED)
    private var waiting = 0

    init {
        scope.launch(dispatcher) {
            for (next in queue) {
                if (next.stillWanted()) shared.emit(next.event)
                synchronized(queue) { waiting-- }
            }
        }
    }

    /** [stillWanted] is asked when the turn of the event comes: the tab can be closed by then. */
    fun tell(event: TerminalEvent, stillWanted: () -> Boolean) {
        synchronized(queue) {
            val atOnce = event !is TerminalEvent.Output && waiting == 0
            if (!atOnce || !shared.tryEmit(event)) {
                waiting++
                queue.trySend(Waiting(event, stillWanted))
            }
        }
    }

    private companion object {
        const val BUFFER_CAPACITY = 1024
    }
}

/** Everything one tab says to the rest of the app. */
internal class TerminalVoice(private val tabId: String, private val queue: TerminalEventQueue) {
    /** For a window that opens after it was said. */
    @Volatile
    var shown: TerminalEvent.StateChanged? = null
        private set

    @Volatile
    private var chapter = 0

    /** What was said before and is still waiting is dropped. */
    fun startAfresh() {
        chapter++
    }

    fun show(state: TerminalEvent.StateChanged) {
        shown = state
        tell(state)
    }

    fun output(data: String) = tell(TerminalEvent.Output(tabId, data))

    fun words(text: String, by: String, inTab: Boolean = true) {
        if (inTab) output("\r\n[$by] $text\r\n")
        tell(TerminalEvent.Error(tabId, text))
    }

    fun locked(reason: String) = tell(TerminalEvent.DataExpired(tabId, reason = reason))

    fun forget() {
        shown = null
    }

    private fun tell(event: TerminalEvent) {
        val now = chapter
        queue.tell(event) { chapter == now }
    }
}
