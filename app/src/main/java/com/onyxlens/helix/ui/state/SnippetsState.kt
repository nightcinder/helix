package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What somebody did on the Snippets page. It lives as long as the window and not as long as the page, because turning
 * the phone or another layout can build the page anew. For the main thread, like all state of the UI.
 */
@Stable
class SnippetsState {
    var query: String by mutableStateOf("")

    /** Where the snippets run. It changes only when somebody picks another host, and may name one that is gone. */
    var hostId: Long? by mutableStateOf(null)
        private set

    /** The snippet that somebody wants to run while no host is chosen. */
    var asksHostFor: Long? by mutableStateOf(null)
        private set

    private var pages by mutableIntStateOf(0)

    /** The page is on the screen, and shows by itself how a run ended. */
    val inView: Boolean get() = pages > 0

    fun pageShown(shown: Boolean) {
        pages += if (shown) 1 else -1
    }

    /** The host an opened page begins with. Later calls change nothing, so the host never moves by itself. */
    fun beginWith(id: Long?) {
        if (hostId == null) hostId = id
    }

    fun pick(id: Long) {
        hostId = id
        asksHostFor = null
    }

    fun askHostFor(snippetId: Long) {
        asksHostFor = snippetId
    }

    fun clearQuestion() {
        asksHostFor = null
    }

    /** Somebody left the page. The next time it begins anew. */
    fun close() {
        query = ""
        hostId = null
        asksHostFor = null
    }
}
