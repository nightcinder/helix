package com.onyxlens.helix.ui.spatial

import android.app.Dialog
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The cockpit asks its window's dispatcher whether a menu or page is open. A BackHandler has to end up there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UrxrBackHandlerTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun backHandlerInASecondWindow_isSeenByThatWindowsOwner() {
        var menuOpen by mutableStateOf(false)
        val owner = composeRule.runOnUiThread { showWindow { if (menuOpen) BackHandler { menuOpen = false } } }
        composeRule.waitForIdle()
        assertFalse(owner.onBackPressedDispatcher.hasEnabledCallbacks())

        menuOpen = true
        composeRule.waitForIdle()
        assertTrue(owner.onBackPressedDispatcher.hasEnabledCallbacks())

        composeRule.runOnUiThread { owner.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(false, menuOpen)
        assertFalse(owner.onBackPressedDispatcher.hasEnabledCallbacks())
    }

    private fun showWindow(content: @Composable () -> Unit): UrxrPresentationOwner {
        val owner = UrxrPresentationOwner()
        val window = Dialog(composeRule.activity)
        window.window?.decorView?.apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeOnBackPressedDispatcherOwner(owner)
        }
        window.setContentView(
            ComposeView(composeRule.activity).apply {
                setContent { CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner) { content() } }
            },
        )
        window.show()
        owner.resume()
        return owner
    }
}
