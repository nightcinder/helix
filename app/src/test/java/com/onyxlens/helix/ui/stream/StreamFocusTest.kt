package com.onyxlens.helix.ui.stream

import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.model.StreamConnectionStatus
import com.onyxlens.helix.core.model.StreamFailure
import com.onyxlens.helix.core.model.StreamInputEvent
import com.onyxlens.helix.core.model.StreamTransportMode
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.stream.PcWaker
import com.onyxlens.helix.core.stream.WakeRefusal
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.parts.HelixMenuHost
import com.onyxlens.helix.ui.parts.PageOver
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Who gets the keys while the stream and a field to type in are in one window. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h900dp")
class StreamFocusTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val desk = TermixHost(id = 3, name = "desk", ip = "192.0.2.20")
    private val client = FakeMoonlightStreamClient()
    private val viewModel by lazy { StreamViewModel(client, FakeClipboardBridge()) }
    private var hosts = LaunchHosts(
        hosts = listOf(LaunchHost(desk, HostStatus.ONLINE)),
        pickHere = true,
        loading = false,
        failed = false,
        onRefresh = {},
        onWake = {},
        onShowStream = {},
    )
    private val waker = object : PcWaker {
        override val signedIn = MutableStateFlow(true)
        override suspend fun wake(host: TermixHost): WakeRefusal? = null
        override suspend fun isUp(host: TermixHost): Boolean? = false
    }
    private val field = FocusRequester()
    private var entersInTheField = 0
    private var streamShown by mutableStateOf(true)
    private var pageOpen by mutableStateOf(false)

    @Composable
    private fun Field() {
        BasicTextField(
            state = rememberTextFieldState(),
            modifier = Modifier
                .size(200.dp, 48.dp)
                .testTag(FIELD)
                .focusRequester(field)
                .onPreviewKeyEvent { event ->
                    if (event.key == Key.Enter && event.type == KeyEventType.KeyDown) entersInTheField++
                    false
                },
        )
    }

    private fun show() {
        viewModel.selectHost(desk)
        composeRule.setContent {
            HelixTheme {
                HelixMenuHost {
                    Row {
                        Field()
                        Box(Modifier.size(660.dp, 680.dp).testTag(STREAM)) {
                            PageOver(
                                page = Unit.takeIf { pageOpen },
                                sameWhen = { it },
                                pageContent = { Text("Settings") },
                            ) {
                                if (streamShown) {
                                    StreamScreen(viewModel, launchHosts = { hosts }, controlsInHeader = true)
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun typeInTheField() {
        composeRule.runOnIdle { field.requestFocus() }
        composeRule.onNodeWithTag(FIELD).assertIsFocused()
    }

    private fun streamIs(status: StreamConnectionStatus) {
        client._state.value = StreamConnectionState(
            status,
            activeTransport = StreamTransportMode.DIRECT_UDP,
            targetHostIp = desk.ip,
        )
        composeRule.waitForIdle()
    }

    private fun streamFails() {
        client.fail(StreamFailure.LOST, "Connection lost", hostIp = desk.ip)
        composeRule.waitForIdle()
    }

    private fun pressEnter() {
        composeRule.onRoot().performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
    }

    private fun enterStaysInTheField() {
        composeRule.onNodeWithTag(FIELD).assertIsFocused()
        val before = entersInTheField
        val starts = client.connects
        client.sentKeys.clear()
        pressEnter()
        assertEquals("the field gets the key", before + 1, entersInTheField)
        assertEquals("nothing starts", starts, client.connects)
        // A mouse that rests on the picture may still send where it is.
        assertEquals("the PC gets no key", emptyList<StreamInputEvent.Key>(), client.sentKeys)
    }

    private fun enterGoesToThePc() {
        val before = entersInTheField
        client.sentKeys.clear()
        pressEnter()
        assertTrue("the PC gets the key", client.sentKeys.isNotEmpty())
        assertEquals("the field does not", before, entersInTheField)
    }

    @Test
    fun theLaunchScreenAppears_whileSomebodyTypes() {
        streamShown = false
        show()
        typeInTheField()
        streamShown = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Start").assertExists()
        enterStaysInTheField()
    }

    @Test
    fun theStreamFails_whileSomebodyTypes() {
        show()
        streamIs(StreamConnectionStatus.Connected)
        typeInTheField()
        streamFails()
        enterStaysInTheField()
    }

    @Test
    fun aStartFails_whileSomebodyTypes() {
        show()
        typeInTheField()
        streamIs(StreamConnectionStatus.Connecting)
        streamFails()
        enterStaysInTheField()
    }

    @Test
    fun theStreamFails_whileItHasTheKeyboard() {
        show()
        streamIs(StreamConnectionStatus.Connected)
        enterGoesToThePc()
        streamFails()
        pressEnter()
        pressEnter()
        assertEquals("the key was for the PC", 0, client.connects)
        assertEquals(0, entersInTheField)
        composeRule.onNodeWithTag(STREAM).performTouchInput { click(Offset(8f, 8f)) }
        composeRule.waitForIdle()
        pressEnter()
        assertEquals("now it is for the launch screen", 1, client.connects)
    }

    @Test
    fun thePcEndsTheStream_whileItHasTheKeyboard() {
        show()
        streamIs(StreamConnectionStatus.Connected)
        client._state.value = StreamConnectionState(
            StreamConnectionStatus.Disconnected,
            targetHostIp = desk.ip,
            errorMessage = "The host ended the stream",
        )
        composeRule.waitForIdle()
        pressEnter()
        assertEquals(0, client.connects)
    }

    @Test
    fun aStreamThatBreaksOff_isNotStoppedByAKeyForThePc() {
        show()
        streamIs(StreamConnectionStatus.Connected)
        streamIs(StreamConnectionStatus.Reconnecting)
        composeRule.onRoot().performKeyInput { pressKey(Key.Enter) }
        composeRule.onRoot().performKeyInput { pressKey(Key.Spacebar) }
        composeRule.waitForIdle()
        assertEquals(0, client.disconnects)
        streamFails()
        pressEnter()
        assertEquals(0, client.connects)
        streamIs(StreamConnectionStatus.Connected)
        enterGoesToThePc()
    }

    @Test
    fun afterAStopByTheUser_enterStarts() {
        show()
        streamIs(StreamConnectionStatus.Connected)
        composeRule.runOnIdle { viewModel.disconnect() }
        composeRule.waitForIdle()
        pressEnter()
        assertEquals(1, client.connects)
    }

    @Test
    fun aWheelAndAMouseThatOnlyTrembles_leaveTheKeysInTheField() {
        show()
        typeInTheField()
        streamIs(StreamConnectionStatus.Connected)
        composeRule.onNodeWithTag(STREAM).performMouseInput {
            enter(center)
            scroll(1f)
            moveTo(center)
            moveBy(Offset(0.4f, 0f))
            scroll(-1f)
        }
        composeRule.waitForIdle()
        enterStaysInTheField()
        composeRule.onNodeWithTag(STREAM).performMouseInput { moveBy(Offset(20f, 0f)) }
        composeRule.waitForIdle()
        enterGoesToThePc()
    }

    @Test
    fun aPageOverTheStreamCloses_whileSomebodyTypes() {
        pageOpen = true
        show()
        typeInTheField()
        pageOpen = false
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Start").assertExists()
        enterStaysInTheField()
    }

    @Test
    fun aPressOnStart_takesTheKeysFromTheFieldForThePicture() {
        show()
        typeInTheField()
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()
        assertEquals(1, client.connects)
        composeRule.onNodeWithTag(FIELD).assertIsNotFocused()
        enterGoesToThePc()
    }

    @Test
    fun aStartIsUnderWay_andSomebodyGoesBackToTheField() {
        show()
        streamIs(StreamConnectionStatus.Connecting)
        typeInTheField()
        streamIs(StreamConnectionStatus.Connected)
        enterStaysInTheField()
    }

    @Test
    fun aTapOnThePicture_givesItTheKeys() {
        show()
        typeInTheField()
        streamIs(StreamConnectionStatus.Connected)
        enterStaysInTheField()
        composeRule.onNodeWithTag(STREAM).performTouchInput { click(center) }
        composeRule.waitForIdle()
        enterGoesToThePc()
    }

    /** Somebody types, presses the button, and the PC wakes up when the result is completed. */
    private fun wakeFromTheField(): CompletableDeferred<Boolean> {
        val takesStreams = CompletableDeferred<Boolean>()
        client.takesStreams = { takesStreams.await() }
        hosts = hosts.copy(
            hosts = listOf(LaunchHost(desk, HostStatus.SLEEPING, canWake = true)),
            onWake = { viewModel.wakeAndStart(it, waker) },
        )
        show()
        typeInTheField()
        composeRule.onNodeWithText("Wake and start").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Waking desk").assertExists()
        composeRule.onNodeWithTag(FIELD).assertIsNotFocused()
        return takesStreams
    }

    @Test
    fun aWakeThatEndsInAPicture_givesItTheKeys() {
        val takesStreams = wakeFromTheField()
        composeRule.runOnIdle { takesStreams.complete(true) }
        composeRule.waitForIdle()
        assertEquals(1, client.connects)
        enterGoesToThePc()
    }

    @Test
    fun aWakeThatEndsInAPicture_whileSomebodyTypesAgain() {
        val takesStreams = wakeFromTheField()
        typeInTheField()
        composeRule.runOnIdle { takesStreams.complete(true) }
        composeRule.waitForIdle()
        assertEquals(1, client.connects)
        enterStaysInTheField()
    }

    @Test
    fun aStreamComesBackByItself_whileSomebodyTypes() {
        show()
        streamIs(StreamConnectionStatus.Connected)
        typeInTheField()
        streamIs(StreamConnectionStatus.Reconnecting)
        enterStaysInTheField()
        streamIs(StreamConnectionStatus.Connected)
        enterStaysInTheField()
    }

    @Test
    fun aStreamThatHadTheKeys_hasThemAgainWhenItComesBack() {
        show()
        streamIs(StreamConnectionStatus.Connected)
        streamIs(StreamConnectionStatus.Reconnecting)
        streamIs(StreamConnectionStatus.Connected)
        enterGoesToThePc()
    }

    private fun showAlone() {
        viewModel.selectHost(desk)
        composeRule.setContent { HelixTheme { StreamScreen(viewModel, launchHosts = { hosts }) } }
        composeRule.waitForIdle()
    }

    @Test
    fun aPictureAloneInItsWindow_getsTheKeysByItself() {
        showAlone()
        streamIs(StreamConnectionStatus.Connected)
        enterGoesToThePc()
    }

    @Test
    fun aWindowThatOpensOnARunningStream_getsTheKeysByItself() {
        client._state.value = StreamConnectionState(
            StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
            targetHostIp = desk.ip,
        )
        showAlone()
        enterGoesToThePc()
    }

    @Test
    fun aButtonThatDisappears_leavesTheFocusToTheLaunchScreen() {
        val button = FocusRequester()
        var buttonShown by mutableStateOf(true)
        composeRule.setContent {
            val focus = rememberStreamFocus()
            Row {
                Field()
                Row(focus.area) {
                    Box(Modifier.size(48.dp).testTag(LAUNCH).focusRequester(focus.launchScreen).focusable())
                    if (buttonShown) Box(Modifier.size(48.dp).focusRequester(button).focusable())
                }
            }
        }
        composeRule.runOnIdle { button.requestFocus() }
        composeRule.runOnIdle { buttonShown = false }
        composeRule.onNodeWithTag(LAUNCH).assertIsFocused()

        composeRule.runOnIdle { buttonShown = true }
        composeRule.runOnIdle { button.requestFocus() }
        typeInTheField()
        composeRule.runOnIdle { buttonShown = false }
        composeRule.onNodeWithTag(FIELD).assertIsFocused()
    }

    /** Three things in a row: a field, what stands for the launch screen, and a button on it. */
    private fun showParts(state: () -> StreamConnectionState, onEnter: () -> Unit) {
        composeRule.setContent {
            val focus = rememberStreamFocus()
            val stream = state()
            SideEffect { focus.streamIs(stream) }
            Row(
                Modifier.onKeyEvent {
                    if (it.key == Key.Enter && it.type == KeyEventType.KeyDown) onEnter()
                    false
                },
            ) {
                Field()
                Row(focus.area.then(focus.content)) {
                    Box(Modifier.size(48.dp).testTag(LAUNCH).focusRequester(focus.launchScreen).focusable())
                    Box(Modifier.size(48.dp).testTag(BUTTON).focusable())
                }
            }
        }
        composeRule.onNodeWithTag(LAUNCH).requestFocus()
    }

    @Test
    fun afterADrop_theKeysWaitForTabOrAnArrow() {
        val picture = StreamConnectionState(
            StreamConnectionStatus.Connected,
            activeTransport = StreamTransportMode.DIRECT_UDP,
        )
        val broken = StreamConnectionState(StreamConnectionStatus.Reconnecting)
        var state by mutableStateOf(picture)
        var enters = 0
        showParts({ state }, onEnter = { enters++ })
        for (key in listOf(Key.Tab, Key.DirectionRight, Key.DirectionDown)) {
            enters = 0
            state = picture
            composeRule.onNodeWithTag(LAUNCH).requestFocus()
            state = broken
            composeRule.waitForIdle()
            pressEnter()
            assertEquals("held back before $key", 0, enters)
            composeRule.onNodeWithTag(LAUNCH).assertIsFocused()

            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.onNodeWithTag(BUTTON).assertIsFocused()
            pressEnter()
            assertEquals("goes through after $key", 1, enters)
        }
    }

    private companion object {
        const val BUTTON = "button"
        const val FIELD = "field"
        const val LAUNCH = "launch"
        const val STREAM = "stream"
    }
}
