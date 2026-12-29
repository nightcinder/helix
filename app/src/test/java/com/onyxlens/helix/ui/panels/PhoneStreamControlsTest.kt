package com.onyxlens.helix.ui.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.parts.HelixMenuHost
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The controls a phone has while a stream runs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h1600dp")
class PhoneStreamControlsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val client = FakeMoonlightStreamClient()
    private val viewModel by lazy { StreamViewModel(client, FakeClipboardBridge()) }

    private fun show(widthDp: Int = 360) {
        client._state.value = StreamConnectionState(
            status = StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
        )
        composeRule.setContent {
            HelixTheme {
                HelixMenuHost {
                    Box(Modifier.width(widthDp.dp)) {
                        PhoneStreamControlsRow(viewModel, compact = phoneControlsCompact(widthDp))
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun keyboardKeysClipboardAndEndAreThereByName() {
        show()
        for (name in listOf("Keyboard", "Keys", "Clipboard", "End")) {
            composeRule.onNodeWithText(name).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun keyboardAsksForTheSoftKeyboardAndPutsItAway() {
        show()
        composeRule.onNodeWithContentDescription("Keyboard").performClick()
        assertTrue(viewModel.uiState.value.keyboardRequested)
        composeRule.onNodeWithContentDescription("Hide keyboard").performClick()
        assertEquals(false, viewModel.uiState.value.keyboardRequested)
    }

    @Test
    fun theKeysMenuDoesNotRepeatTheKeyboard() {
        show()
        composeRule.onNodeWithText("Keys").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Alt + Tab").assertExists()
        composeRule.onNodeWithText("Hide keyboard").assertDoesNotExist()
        composeRule.onNodeWithText("Keyboard").assertExists()
        composeRule.onNodeWithText("Windows key").performClick()
        composeRule.waitForIdle()
        assertTrue(client.lastSentInput != null)
    }

    @Test
    fun endEndsTheStream() {
        show()
        composeRule.onNodeWithText("End").performClick()
        composeRule.waitForIdle()
        assertEquals(1, client.disconnects)
        composeRule.onNodeWithText("End").assertDoesNotExist()
    }
}
