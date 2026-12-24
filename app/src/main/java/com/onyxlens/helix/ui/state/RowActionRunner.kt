package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.DockerActionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Runs the actions on containers and stacks, and keeps what each row says about its own. */
internal class RowActionRunner(
    private val state: MutableStateFlow<WorkspaceUiState>,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    /**
     * Gives the error, or null when Docker took it. Returns null at once, and does nothing, while the row is busy.
     * [worked] is asked after a call without an error.
     */
    fun start(
        key: RowKey,
        verb: RowVerb,
        worked: () -> Boolean = { true },
        call: suspend () -> Result<DockerActionResult>,
    ): Deferred<Throwable?>? {
        if (state.value.actions[key]?.phase == ActionPhase.BUSY) return null
        state.update { it.copy(actions = it.actions + (key to RowAction(verb, ActionPhase.BUSY))) }
        return scope.async {
            val error = call().exceptionOrNull()
            val end = when {
                error != null -> RowAction(verb, ActionPhase.FAILED, reasonOf(error))
                worked() -> RowAction(verb, ActionPhase.DONE)
                else -> RowAction(verb, ActionPhase.UNSEEN)
            }
            // Signing out clears the actions; a reply that comes later must not bring one back.
            val now = clockMs()
            state.update {
                if (key !in it.actions) return@update it
                it.copy(actions = it.actions + (key to end), endedAt = it.endedAt + (key to now))
            }
            if (end.phase == ActionPhase.DONE) scope.launch { dropLater(key, end) }
            error
        }
    }

    private suspend fun dropLater(key: RowKey, end: RowAction) {
        delay(DONE_NOTE_MS)
        state.update { if (it.actions[key] === end) it.copy(actions = it.actions - key) else it }
    }
}
