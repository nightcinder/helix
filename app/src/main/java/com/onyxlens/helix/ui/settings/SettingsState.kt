package com.onyxlens.helix.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/** What Settings ask before something is lost. */
enum class SettingsQuestion { LEAVE, SIGN_OUT }

/**
 * Whether Settings are open in a window, at which page, what was typed there and not saved, and what they ask. One
 * record for the whole window, so it outlives the page and the layout.
 */
@Stable
class SettingsState internal constructor(
    isOpen: Boolean = false,
    section: SettingsSection = SettingsSection.entries.first(),
    pageOpen: Boolean = false,
    typed: Map<SettingsField, String> = emptyMap(),
) {
    var isOpen by mutableStateOf(isOpen)
        private set
    var section by mutableStateOf(section)
        private set

    /** Only counts where the list and a page do not fit side by side: false is the list. */
    var pageOpen by mutableStateOf(pageOpen)

    private val drafts = mutableStateMapOf<SettingsField, String>().apply { putAll(typed) }

    private var asked by mutableStateOf<Asked?>(null)

    /** The question at the top of the page. There is one at a time: the last one that was asked. */
    val question: SettingsQuestion? get() = asked?.question
    val hasUnsaved: Boolean get() = drafts.isNotEmpty()

    /** Opens at [section]; without one at the list, or at the page it was left at when there is room for both. */
    fun open(section: SettingsSection? = null) {
        if (!isOpen || section != null) pageOpen = section != null
        if (section != null) this.section = section
        isOpen = true
        // Asked for by themselves now, so an answer to the question no longer closes them.
        asked = asked?.let { Asked(it.question, it.then) }
    }

    /** What was typed in [field] and is not saved, or null. */
    internal fun draft(field: SettingsField): String? = drafts[field]

    /** [saved] is what the field holds without the typing: the same text again is nothing to save. */
    internal fun type(field: SettingsField, text: String, saved: String) {
        // Whoever types on has decided to stay.
        if (question == SettingsQuestion.LEAVE) asked = null
        if (text.trim() == saved) drafts.remove(field) else drafts[field] = text
    }

    /** What is saved by now needs no saving any more. With nothing left to lose, the way out that waited is free. */
    internal fun settle(saved: Map<SettingsField, String>) {
        saved.forEach { (field, value) -> if (drafts[field]?.trim() == value) drafts.remove(field) }
        if (!hasUnsaved && question == SettingsQuestion.LEAVE) agree()
    }

    /** Closes Settings when they are open, and goes on with [then]. Asks first when something typed would be lost. */
    fun leave(then: () -> Unit = {}) {
        asked = Asked(SettingsQuestion.LEAVE, then)
        if (!hasUnsaved) agree()
    }

    /** Every "Sign out" ends up here. Settings open for the question when they are closed. */
    fun askToSignOut(signOut: () -> Unit) {
        // Asked again, it still knows that Settings were closed before.
        val opened = !isOpen || (question == SettingsQuestion.SIGN_OUT && asked?.opened == true)
        if (!isOpen) open(SettingsSection.ACCOUNT)
        asked = Asked(SettingsQuestion.SIGN_OUT, signOut, opened)
    }

    /** The answer is no, or nobody sees the question any more. */
    internal fun stay() {
        val onlyForThis = asked?.opened == true && !hasUnsaved
        asked = null
        if (onlyForThis) isOpen = false
    }

    /** The answer is yes. Only the first press counts. */
    internal fun agree() {
        val then = asked?.then ?: return
        forget()
        then()
    }

    /** Closes Settings without a question. What was typed is gone. */
    internal fun forget() {
        drafts.clear()
        asked = null
        isOpen = false
    }

    /** [opened]: Settings were closed until this was asked. */
    private class Asked(val question: SettingsQuestion, val then: () -> Unit, val opened: Boolean = false)

    internal companion object {
        /** How many values come before the pairs of field and text. */
        private const val PLACE = 3

        val Saver = listSaver<SettingsState, Any>(
            save = { state ->
                listOf(state.isOpen, state.section.name, state.pageOpen) +
                    state.drafts.flatMap { (field, text) -> listOf(field.name, text) }
            },
            restore = { saved -> restore(saved) },
        )

        /** What another version saved can have another shape; then Settings are simply closed. */
        private fun restore(saved: List<Any>): SettingsState {
            val section = SettingsSection.entries.firstOrNull { it.name == saved.getOrNull(1) }
            if (saved.size < PLACE || section == null) return SettingsState()
            val typed = saved.drop(PLACE).chunked(2).mapNotNull { pair ->
                SettingsField.entries.firstOrNull { it.name == pair.first() }?.let { it to pair.last().toString() }
            }
            return SettingsState(
                isOpen = saved[0] == true,
                section = section,
                pageOpen = saved[2] == true,
                typed = typed.toMap(),
            )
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
 * The settings of a window, for [LocalWindowSettings]. Called before anything the window shows, because the last one
 * to ask for Back gets it first: when nothing else wants it, it would close the window over what was typed.
 * [uncover] takes away what lies over the layout.
 */
@Composable
fun rememberWindowSettings(uncover: () -> Unit = {}): SettingsState {
    val settings = rememberSettingsState()
    BackHandler(enabled = settings.hasUnsaved) {
        uncover()
        settings.leave()
    }
    return settings
}

/**
 * What was typed goes with the sign-in, also in a window where nobody pressed "Sign out". A window that is built again
 * is not signed in for a moment, and that is no sign-out. [alsoForget] is what else the window has of the account.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun ForgetAtSignOut(settings: SettingsState, signedIn: Boolean, alsoForget: () -> Unit = {}) {
    var before by remember { mutableStateOf(false) }
    LaunchedEffect(settings, signedIn) {
        if (before && !signedIn) {
            settings.forget()
            alsoForget()
        }
        before = signedIn
    }
}
