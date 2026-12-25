package com.onyxlens.helix.ui.settings

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsStateTest {

    private fun saved(state: SettingsState): Any =
        with(SettingsState.Saver) { SaverScope { true }.save(state) } ?: error("not saved")

    @Test
    fun withoutASection_aNarrowPanelStartsAtTheList_andAnotherPressChangesNothing() {
        val state = SettingsState()
        state.open()
        assertFalse(state.pageOpen)
        state.open(SettingsSection.MEDIA)
        assertTrue(state.pageOpen)
        state.open()
        assertTrue("already open at a page", state.pageOpen)

        state.leave()
        state.open()
        assertFalse(state.pageOpen)
        assertEquals("the list still says which was the last", SettingsSection.MEDIA, state.section)
    }

    @Test
    fun leaving_goesOnWithWhatWasAsked_alsoWhenNothingIsOpen() {
        val state = SettingsState()
        var went = 0
        state.leave { went++ }
        state.open()
        state.leave { went++ }
        assertEquals(2, went)
        assertFalse(state.isOpen)
    }

    @Test
    fun theOpenPage_isRestored() {
        val state = SettingsState().apply { open(SettingsSection.SERVERS) }
        val restored = SettingsState.Saver.restore(saved(state)) ?: error("not restored")
        assertTrue(restored.isOpen)
        assertTrue(restored.pageOpen)
        assertEquals(SettingsSection.SERVERS, restored.section)
    }

    @Test
    fun whatAnotherVersionSaved_leavesTheSettingsClosed() {
        for (old in listOf(listOf<Any>(true, "TERMINAL_KEYS", true), listOf<Any>(true), listOf<Any>())) {
            assertFalse(SettingsState.Saver.restore(old)?.isOpen ?: false)
        }
    }

    private data class Seen(
        val open: Boolean,
        val text: String? = null,
        val question: SettingsQuestion? = null,
        val went: String = "",
    )

    private var went = ""

    private fun step(run: SettingsState.() -> Unit) = run

    /** Every place the settings can be in, and how they get there. The ways on that wait there are the "first" ones. */
    private val places: Map<String, SettingsState.() -> Unit> = mapOf(
        "closed" to step {},
        "open" to step { open() },
        "typed" to step { typeNew() },
        "asked to leave" to step {
            typeNew()
            leave { went += "first" }
        },
        "asked to sign out" to step { askToSignOut { went += "first" } },
        "typed, asked to sign out" to step {
            typeNew()
            askToSignOut { went += "first" }
        },
    )

    private val events: Map<String, SettingsState.() -> Unit> = mapOf(
        "open" to step { open() },
        "type" to step { typeNew() },
        "saved" to step { settle(mapOf(SettingsField.TERMIX to NEW)) },
        "leave" to step { leave { went += "left" } },
        "sign out" to step { askToSignOut { went += "out" } },
        "no" to step { stay() },
        "yes, twice" to step {
            agree()
            agree()
        },
        "signed out elsewhere" to step { forget() },
    )

    private fun SettingsState.typeNew() {
        open(SettingsSection.SERVERS)
        type(SettingsField.TERMIX, NEW, saved = OLD)
    }

    @Test
    fun everyEvent_inEveryPlace() {
        val leave = SettingsQuestion.LEAVE
        val out = SettingsQuestion.SIGN_OUT
        val closed = Seen(open = false)
        val open = Seen(open = true)
        val typed = Seen(open = true, text = NEW)
        val expected = mapOf(
            "closed" to listOf(
                open, typed, closed, closed.copy(went = "left"), open.copy(question = out), closed, closed, closed,
            ),
            "open" to listOf(
                open, typed, open, closed.copy(went = "left"), open.copy(question = out), open, open, closed,
            ),
            "typed" to listOf(
                typed, typed, open, typed.copy(question = leave), typed.copy(question = out), typed, typed, closed,
            ),
            "asked to leave" to listOf(
                typed.copy(question = leave), typed, closed.copy(went = "first"), typed.copy(question = leave),
                typed.copy(question = out), typed, closed.copy(went = "first"), closed,
            ),
            "asked to sign out" to listOf(
                open.copy(question = out), typed.copy(question = out), open.copy(question = out),
                closed.copy(went = "left"), open.copy(question = out), closed, closed.copy(went = "first"), closed,
            ),
            "typed, asked to sign out" to listOf(
                typed.copy(question = out), typed.copy(question = out), open.copy(question = out),
                typed.copy(question = leave), typed.copy(question = out), typed, closed.copy(went = "first"), closed,
            ),
        )
        for ((place, goThere) in places) {
            events.entries.forEachIndexed { index, (event, run) ->
                went = ""
                val state = SettingsState().apply(goThere).apply(run)
                val seen = Seen(state.isOpen, state.draft(SettingsField.TERMIX), state.question, went)
                assertEquals("$place, then $event", expected.getValue(place)[index], seen)
            }
        }
    }

    @Test
    fun ofTwoWaysOn_theLastOneIsTaken() {
        for (second in listOf("leave" to "left", "sign out" to "out")) {
            for (place in listOf("asked to leave", "typed, asked to sign out")) {
                went = ""
                val state = SettingsState().apply(places.getValue(place)).apply(events.getValue(second.first))
                state.agree()
                assertEquals("$place, then ${second.first}", second.second, went)
                assertFalse(state.isOpen)
            }
        }
    }

    @Test
    fun askedToSignOut_theSettingsCloseAgain_unlessTheyAreWantedByNow() {
        for ((wanted, stayOpen) in listOf("sign out" to false, "open" to true, "type" to true)) {
            val state = SettingsState().apply { askToSignOut {} }.apply(events.getValue(wanted))
            state.stay()
            assertEquals(wanted, stayOpen, state.isOpen)
        }
    }

    @Test
    fun typedBackToWhatItWas_isNothingToSave() {
        val state = SettingsState().apply { typeNew() }
        state.type(SettingsField.TERMIX, " $OLD ", saved = OLD)
        assertFalse(state.hasUnsaved)
    }

    @Test
    fun unsavedText_isRestored() {
        val restored = SettingsState.Saver.restore(saved(SettingsState().apply { typeNew() })) ?: error("not restored")
        assertEquals(NEW, restored.draft(SettingsField.TERMIX))
        assertTrue(restored.isOpen)
    }

    private companion object {
        const val OLD = "https://old.example.com"
        const val NEW = "https://new.example.com"
    }
}
