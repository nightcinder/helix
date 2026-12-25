@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.onyxlens.helix.core.model.AuthentikConfig

/** The addresses are saved together, and only when each one that changed can be opened. */
@Composable
internal fun ServersPage(state: SettingsState, config: AuthentikConfig, onSave: (AuthentikConfig) -> Unit) {
    val addresses = serverAddresses(config)
    val typed = addresses.keys.mapNotNull { field -> state.draft(field)?.let { field to it } }.toMap()
    // Reasons come after Save, not while an address is only half typed.
    var refused by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<Set<SettingsField>>(emptySet()) }
    addresses.forEach { (field, address) ->
        val draft = typed[field]
        FieldTile(
            label = field.label,
            value = draft ?: address,
            onChange = {
                refused = false
                saved = emptySet()
                state.type(field, it, address)
            },
            problem = draft?.takeIf { refused }?.let { addressProblem(field, it) },
        )
    }
    // What is saved is not a draft any more, so without a draft the save has worked.
    SaveRow(unsaved = typed.isNotEmpty(), saved = saved.isNotEmpty()) {
        refused = typed.any { (field, text) -> addressProblem(field, text) != null }
        if (!refused) {
            saved = typed.keys
            onSave(config.withAddresses(typed))
        }
    }
    if (typed.isEmpty() && saved.any { it.required }) {
        SettingsNote("The sign-in was for the old address. If data is missing, sign in again under Account.")
    }
}
