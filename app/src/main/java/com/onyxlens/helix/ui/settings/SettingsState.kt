package com.onyxlens.helix.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/** Whether Settings is open in a window, and at which page. Belongs to the window, so it outlives the page itself. */
@Stable
class SettingsState internal constructor(
    isOpen: Boolean = false,
    section: SettingsSection = SettingsSection.entries.first(),
    pageOpen: Boolean = false,
) {
    var isOpen by mutableStateOf(isOpen)
        private set
    var section by mutableStateOf(section)

    /** Only counts where the list and a page do not fit side by side: false is the list. */
    var pageOpen by mutableStateOf(pageOpen)

    /** Opens at [section]; without one at the list, or at the page it was left at when there is room for both. */
    fun open(section: SettingsSection? = null) {
        if (!isOpen || section != null) pageOpen = section != null
        if (section != null) this.section = section
        isOpen = true
    }

    /** Closes Settings when they are open, and goes on with [then]. */
    fun leave(then: () -> Unit = {}) {
        isOpen = false
        then()
    }

    internal companion object {
        private const val SAVED = 3

        val Saver = listSaver<SettingsState, Any>(
            save = { listOf(it.isOpen, it.section.name, it.pageOpen) },
            restore = { saved -> restore(saved) },
        )

        /** What another version saved can have another shape; then Settings are simply closed. */
        private fun restore(saved: List<Any>): SettingsState {
            val section = SettingsSection.entries.firstOrNull { it.name == saved.getOrNull(1) }
            if (saved.size != SAVED || section == null) return SettingsState()
            return SettingsState(isOpen = saved[0] == true, section = section, pageOpen = saved[2] == true)
        }
    }
}

/** The settings of the window around it. Set where a window starts, so that another layout finds the same ones. */
val LocalWindowSettings = staticCompositionLocalOf<SettingsState?> { null }

/** The settings of the window around it, or its own where nobody set any. */
@Composable
fun rememberSettingsState(): SettingsState =
    LocalWindowSettings.current ?: rememberSaveable(saver = SettingsState.Saver) { SettingsState() }

/**
 * Settings close with the sign-in, also in a window where nobody pressed "Sign out". A window that is built again is
 * not signed in for a moment, and that is no sign-out.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun ForgetAtSignOut(settings: SettingsState, signedIn: Boolean) {
    var before by remember { mutableStateOf(false) }
    LaunchedEffect(settings, signedIn) {
        if (before && !signedIn) settings.leave()
        before = signedIn
    }
}
