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
) {
    /** Gives the error, or null when it worked. Returns null at once, and does nothing, while the row is busy. */
    fun start(key: RowKey, verb: RowVerb, call: suspend () -> Result<DockerActionResult>): Deferred<Throwable?>? {
        if (state.value.actions[key]?.phase == ActionPhase.BUSY) return null
        state.update { it.copy(actions = it.actions + (key to RowAction(verb, ActionPhase.BUSY))) }
        return scope.async {
            val error = call().exceptionOrNull()
            val end = if (error == null) {
                RowAction(verb, ActionPhase.DONE)
            } else {
                RowAction(verb, ActionPhase.FAILED, reasonOf(error))
            }
            // Signing out clears the actions; a reply that comes later must not bring one back.
            state.update { if (key in it.actions) it.copy(actions = it.actions + (key to end)) else it }
            if (error == null) scope.launch { dropLater(key, end) }
            error
        }
    }

    private suspend fun dropLater(key: RowKey, end: RowAction) {
        delay(DONE_NOTE_MS)
        state.update { if (it.actions[key] === end) it.copy(actions = it.actions - key) else it }
    }
}
