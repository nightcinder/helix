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
}
