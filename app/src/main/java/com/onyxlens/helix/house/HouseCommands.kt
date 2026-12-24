package com.onyxlens.helix.house

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Asks something of the house. A tile goes to its target at once, but only the house says that it got there. Without
 * a word from it in [REPORT_WAIT_MS] the tile goes back to what it is and says so.
 */
class HouseCommands internal constructor(
    private val source: HouseSource,
    private val uiState: MutableStateFlow<HouseUiState>,
    private val scope: CoroutineScope,
) {
    /** The newest command of each tile. */
    private val running = mutableMapOf<String, Job>()
    private var attempts = 0L

    fun set(id: String, target: HouseValue) {
        val state = uiState.value
        val shown = state.shown(id)
        if (state.link != HouseLink.LIVE || shown == null) return
        if (shown == target) {
            // It is there, or on its way there. A note about something else that did not work is over.
            uiState.update { it.copy(unchanged = it.unchanged - id) }
            return
        }
        val attempt = ++attempts
        // Only the newest command counts, so one that is still on its way out does not follow it.
        running.remove(id)?.cancel()
        uiState.update { it.withCommand(id, target, attempt) }
        running[id] = scope.launch {
            passOn(id, target)
            uiState.update { it.withoutAnswer(id, attempt) }
        }
    }

    /** Returns when time is up, or at once when the house would not take it. Either way the tile tells. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // A source fails in its own way; the tile tells.
    private suspend fun passOn(id: String, target: HouseValue) {
        try {
            withTimeoutOrNull<Unit>(REPORT_WAIT_MS) {
                source.set(id, target)
                awaitCancellation()
            }
        } catch (refused: Exception) {
            // Ends here when this command was cancelled. A time limit of the source itself is a refusal.
            currentCoroutineContext().ensureActive()
        }
    }

    /** The same command once more. The note can be old by now, so opening a door asks again. */
    fun retry(id: String) {
        val target = uiState.value.unchanged[id]?.target ?: return
        if (target == HouseValue.Shut(false)) pressDoor(id) else set(id, target)
    }

    fun step(id: String, up: Boolean) {
        val tile = uiState.value.rooms.tile(id) as? HouseTile.Stepper ?: return
        val now = (uiState.value.shown(id) as? HouseValue.Number)?.number ?: return
        set(id, HouseValue.Number((if (up) now + tile.step else now - tile.step).coerceIn(tile.range)))
    }

    /** Shutting is safe and happens at once. Opening asks first. */
    fun pressDoor(id: String) {
        if (uiState.value.shown(id) == HouseValue.Shut(true)) {
            uiState.update { it.copy(askingId = id) }
        } else {
            set(id, HouseValue.Shut(true))
        }
    }

    fun openAskedDoor() {
        uiState.value.askingId?.let { set(it, HouseValue.Shut(false)) }
    }

    fun dismissQuestion() = uiState.update { it.copy(askingId = null) }

    internal fun cancelAll() {
        running.values.forEach { it.cancel() }
        running.clear()
    }

    companion object {
        const val REPORT_WAIT_MS = 5_000L
    }
}
