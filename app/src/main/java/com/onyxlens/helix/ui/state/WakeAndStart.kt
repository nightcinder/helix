package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Immutable
import com.onyxlens.helix.core.model.StreamConfig
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.MoonlightStreamClient
import com.onyxlens.helix.core.stream.PcWaker
import com.onyxlens.helix.core.stream.WakeFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A stream that waits for its PC to wake up, or the reason why it no longer does. */
@Immutable
sealed interface WakeState {
    val host: TermixHost

    /** [progress] is the part of the waiting time that is over. */
    data class Waiting(
        override val host: TermixHost,
        val progress: Float = 0f,
        /** What Termix last said about the PC; null when it did not answer. */
        val seenUp: Boolean? = false,
        /** The PC takes streams, and one is being started. */
        val starting: Boolean = false,
    ) : WakeState

    data class Failed(
        override val host: TermixHost,
        val failure: WakeFailure,
        val reason: String? = null,
    ) : WakeState
}

/**
 * Wakes a PC, waits until it takes streams, and starts one. It tells [WakeWait] what happens and does what follows
 * from it. Everything here runs on one thread, so the events come one after the other.
 *
 * Cancelling [run] ends the wait. Whoever does that also ends the session with the number [startUnderWay].
 */
internal class WakeAndStart(
    private val host: TermixHost,
    private val waker: PcWaker,
    private val client: MoonlightStreamClient,
    private val config: () -> StreamConfig,
    private val nextStart: () -> Long,
    private val show: (WakeState?) -> Unit,
    /** Has to end this wait as a Cancel does. */
    private val onSignedOut: () -> Unit,
) {
    private val wait = MutableStateFlow(WakeWait(host))

    /** The number of the start that is under way, or null when there is none. */
    val startUnderWay: Long? get() = wait.value.run { start.takeIf { hasStart } }

    suspend fun run() = coroutineScope {
        val work = launch { work() }
        wait.first { it.phase == WakePhase.OVER }
        work.cancel()
    }

    private suspend fun work() = coroutineScope {
        // Another window may have started something since the button was pressed.
        on { sessionIs(client.state.value) }
        watch()
        if (wait.value.phase == WakePhase.OVER) return@coroutineScope
        val refusal = waker.wake(host)
        on { wakeAnswered(refusal) }
        launch { tick() }
        launch { askTermix() }
        while (true) {
            askThePc()
            wait.first { it.phase == WakePhase.WAITING }
            delay(CHECK_MS)
        }
    }

    private fun CoroutineScope.watch() {
        launch { client.state.collect { session -> on { sessionIs(session) } } }
        launch {
            waker.signedIn.dropWhile { !it }.first { !it }
            onSignedOut()
        }
    }

    private suspend fun askThePc() {
        if (wait.value.phase != WakePhase.WAITING) return
        val asked = config()
        val answers = client.answers(asked)
        val outOfReach = !answers && wait.value.seenUp != false && client.outOfReach(asked)
        // The answer took a while, and another window may have been quicker.
        on { sessionIs(client.state.value) }
        on { pcAsked(answers, outOfReach, nextStart()) }
        val number = startUnderWay ?: return
        // Not taken when another window was quicker. The session it shows then ends this wait.
        client.connectIfFree(config().copy(start = number))
        on { startTaken(client.state.value) }
    }

    private suspend fun tick() {
        while (true) {
            delay(SECOND_MS)
            on { secondPassed(client.state.value) }
        }
    }

    private suspend fun askTermix() {
        while (true) {
            delay(TERMIX_CHECK_MS)
            val up = waker.isUp(host)
            on { termixSaid(up) }
        }
    }

    /** An answer that comes after the wait was cancelled must not bring it back to the screen. */
    private suspend fun on(event: WakeWait.() -> WakeWait) {
        currentCoroutineContext().ensureActive()
        val before = wait.value
        wait.value = before.event()
        if (wait.value.shown != before.shown) show(wait.value.shown)
    }

    private companion object {
        const val SECOND_MS = 1_000L
        const val CHECK_MS = 5_000L
        const val TERMIX_CHECK_MS = 10_000L
    }
}
