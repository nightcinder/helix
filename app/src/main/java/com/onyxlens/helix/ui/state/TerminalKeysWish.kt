package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Somebody opened a session, picked its tab or connected it again, and its terminal has not taken the keyboard yet.
 * A session that opens or comes back by itself never asks: the keyboard then stays where it is.
 */
@Stable
class TerminalKeysWish {
    var asked: Boolean by mutableStateOf(false)
        private set

    /** The tab this wish belongs to, when known. Another tab must not consume it. */
    var forTabId: String? by mutableStateOf(null)
        private set

    /** The terminal has the keyboard now. Set by the terminal on screen. */
    var isInTerminal = false

    fun ask(tabId: String? = null) {
        asked = true
        forTabId = tabId
    }

    fun drop() {
        asked = false
        forTabId = null
    }

    /** Ends the wish if it belonged to [tabId] or had no tab. */
    fun dropFor(tabId: String) {
        if (forTabId == null || forTabId == tabId) drop()
    }

    /** Ends the wish if its tab is no longer in [liveTabIds]. */
    fun keepOnly(liveTabIds: Set<String>) {
        if (forTabId != null && forTabId !in liveTabIds) drop()
    }

    /** True once for each time somebody asked (for [tabId], when given). */
    fun take(tabId: String? = null): Boolean {
        val matches = asked && (tabId == null || forTabId == null || forTabId == tabId)
        if (matches) drop()
        return matches
    }
}
