package com.onyxlens.helix.ui.tree

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.DetachedPanelHeader
import com.onyxlens.helix.DetachedStreamCloseGuard
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.StreamConnectionState
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.settings.SettingsField
import com.onyxlens.helix.ui.settings.SettingsPanel
import com.onyxlens.helix.ui.settings.SettingsQuestion
import com.onyxlens.helix.ui.settings.SettingsSection
import com.onyxlens.helix.ui.settings.SettingsState
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DetachedStreamWindow
import com.onyxlens.helix.ui.state.DetachedWindowIdAllocator
import com.onyxlens.helix.ui.state.DetachedWindowIdStore
import com.onyxlens.helix.ui.state.InMemoryDetachedWindowIdStore
import com.onyxlens.helix.ui.state.SharedPreferencesDetachedWindowIdStore
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The detached stream window's own close paths go through its Settings Leave guard. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h900dp")
class DetachedStreamWindowTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val auth = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) }
    private val dashboard = DashboardViewModel(
        authManager = auth,
        repository = FakeHomelabRepository(),
        displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
    )
    private val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())

    private fun show(settings: SettingsState, onFinish: () -> Unit) {
        composeRule.setContent {
            HelixTheme {
                Column {
                    DetachedPanelHeader(
                        title = "HELIX · STREAM",
                        streamState = StreamConnectionState(),
                        settings = settings,
                        onFinish = onFinish,
                    )
                    if (settings.isOpen) SettingsPanel(dashboard, stream, settings)
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun detachedDock_asksWithUnsavedSettings_andStayKeepsText() {
        val settings = SettingsState().apply {
            open(SettingsSection.SERVERS)
            type(SettingsField.TERMIX, TYPED, saved = SAVED)
        }
        var finished = 0
        show(settings) { finished++ }

        composeRule.onNodeWithText("Dock it back").performClick()
        composeRule.waitForIdle()
        assertEquals(0, finished)
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertNull(settings.question)
        assertTrue(settings.isOpen)
        assertEquals(TYPED, settings.draft(SettingsField.TERMIX))
        assertEquals(0, finished)

        composeRule.onNodeWithText("Dock it back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        assertEquals(1, finished)
        assertFalse(settings.isOpen)
        assertFalse(settings.hasUnsaved)
    }

    @Test
    fun closeButton_asksWithUnsavedSettings() {
        val settings = SettingsState().apply {
            open(SettingsSection.SERVERS)
            type(SettingsField.TERMIX, TYPED, saved = SAVED)
        }
        var finished = 0
        show(settings) { finished++ }

        composeRule.onNodeWithContentDescription("Close Window").performClick()
        composeRule.waitForIdle()
        assertEquals(0, finished)
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        assertEquals(1, finished)
    }

    @Test
    fun detachedClose_withoutUnsavedSettings_finishesDirectly() {
        val settings = SettingsState().apply { open(SettingsSection.SERVERS) }
        var finished = 0
        show(settings) { finished++ }

        composeRule.onNodeWithText("Dock it back").performClick()
        composeRule.waitForIdle()
        assertEquals(1, finished)
        assertNull(settings.question)

        composeRule.onNodeWithContentDescription("Close Window").performClick()
        composeRule.waitForIdle()
        assertEquals(2, finished)
        assertNull(settings.question)
    }

    @Test
    fun closeRequest_forAnotherWindow_isIgnored() {
        val settings = SettingsState().apply { open(SettingsSection.SERVERS) }
        val windowId = DetachedStreamWindow.newWindowId()
        var finished = 0
        composeRule.setContent {
            HelixTheme {
                DetachedStreamCloseGuard(settings, windowId) { finished++ }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { DetachedStreamWindow.requestClose(windowId - 1) }
        composeRule.waitForIdle()
        assertEquals(0, finished)

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(windowId) }
        composeRule.waitForIdle()
        assertEquals(1, finished)
    }

    @Test
    fun attach_reusesSavedWindowId_andDoesNotConsumeTheNextLaunch() {
        val first = DetachedStreamWindow.newWindowId()
        DetachedStreamWindow.expect(first)
        assertEquals(first, DetachedStreamWindow.attach())

        val second = DetachedStreamWindow.newWindowId()
        DetachedStreamWindow.expect(second)
        assertEquals(first, DetachedStreamWindow.attach(first))
        assertEquals(second, DetachedStreamWindow.attach())
    }

    @Test
    fun restoredWindowId_seedsFreshAllocator_soNextIdIsGreater() {
        val allocator = DetachedWindowIdAllocator()
        assertEquals(RESTORED_ID, allocator.attach(savedWindowId = RESTORED_ID))
        assertEquals(RESTORED_ID + 1, allocator.newId())
        assertEquals(3L, allocator.attach(savedWindowId = 3L))
        assertEquals(RESTORED_ID + 2, allocator.newId())
    }

    @Test
    fun restoredWindowId_advancesSingletonAllocator() {
        val restored = DetachedStreamWindow.attach(savedWindowId = LARGE_RESTORED_ID)
        assertEquals(LARGE_RESTORED_ID, restored)
        assertTrue(DetachedStreamWindow.newWindowId() > restored)
    }

    @Test
    fun attach_repeatedAndMixedWithExpected_keepsHighestId_andConsumesExpectedOnce() {
        val allocator = DetachedWindowIdAllocator()
        val expected = allocator.newId()
        allocator.expect(expected)
        assertEquals(9L, allocator.attach(savedWindowId = 9L))
        assertEquals(9L, allocator.attach(savedWindowId = 9L))
        assertEquals(expected, allocator.attach())
        assertEquals(10L, allocator.newId())

        val colliding = DetachedWindowIdAllocator()
        val pending = colliding.newId()
        colliding.expect(pending)
        assertEquals(pending, colliding.attach(savedWindowId = pending))
        assertEquals(pending + 1, colliding.attach())
    }

    @Test
    fun durableHighWaterMark_carriesAcrossProcesses_soNewIdsNeverCollide() {
        val store = InMemoryDetachedWindowIdStore()
        val firstProcess = DetachedWindowIdAllocator(store)
        val first = firstProcess.newId()
        val highestFirstProcess = firstProcess.newId()
        assertEquals(first + 1, highestFirstProcess)

        val secondProcess = DetachedWindowIdAllocator(store)
        val firstOfSecondProcess = secondProcess.newId()
        assertTrue(firstOfSecondProcess > highestFirstProcess)
        assertTrue(secondProcess.newId() > firstOfSecondProcess)
    }

    @Test
    fun freshAllocator_allocatesBeforeRestoredAttach_soIdsStayDistinct() {
        val store = InMemoryDetachedWindowIdStore()
        val previousProcess = DetachedWindowIdAllocator(store)
        val savedId = previousProcess.newId()
        previousProcess.expect(savedId)
        assertEquals(savedId, previousProcess.attach())

        val freshProcess = DetachedWindowIdAllocator(store)
        val freshId = freshProcess.newId()
        freshProcess.expect(freshId)
        assertNotEquals(savedId, freshId)
        assertTrue(freshId > savedId)
        assertEquals(savedId, freshProcess.attach(savedWindowId = savedId))
        assertEquals(freshId, freshProcess.attach())
    }

    @Test
    fun freshAllocator_restoresBeforeFreshAllocation_soIdsStayDistinct() {
        val store = InMemoryDetachedWindowIdStore()
        val savedId = DetachedWindowIdAllocator(store).newId()

        val freshProcess = DetachedWindowIdAllocator(store)
        assertEquals(savedId, freshProcess.attach(savedWindowId = savedId))
        val freshId = freshProcess.newId()
        freshProcess.expect(freshId)
        assertNotEquals(savedId, freshId)
        assertTrue(freshId > savedId)
        assertEquals(freshId, freshProcess.attach())
    }

    @Test
    fun sharedPreferencesStore_persistsMonotonicMarkAcrossStoreInstances() {
        val context = RuntimeEnvironment.getApplication()
        val firstAllocator = DetachedWindowIdAllocator(SharedPreferencesDetachedWindowIdStore(context))
        val savedId = firstAllocator.newId()

        val secondStore = SharedPreferencesDetachedWindowIdStore(context)
        val secondAllocator = DetachedWindowIdAllocator(secondStore)
        val freshId = secondAllocator.newId()
        assertTrue(freshId > savedId)

        secondStore.writeHighWaterMark(freshId - 1)
        assertEquals(freshId, secondStore.readHighWaterMark())
        assertEquals(savedId, secondAllocator.attach(savedWindowId = savedId))
        assertTrue(secondAllocator.newId() > freshId)
    }

    @Test
    fun persistFailure_handsOutNoNewId_andRefusesUnpersistedRestoredId() {
        val failing = object : DetachedWindowIdStore {
            override fun readHighWaterMark(): Long = 0L

            override fun writeHighWaterMark(value: Long) {
                throw IllegalStateException("disk full")
            }
        }
        val allocator = DetachedWindowIdAllocator(failing)
        assertThrows(IllegalStateException::class.java) { allocator.newId() }
        assertThrows(IllegalStateException::class.java) { allocator.attach(savedWindowId = RESTORED_ID) }
    }

    @Test
    fun handledCloseRequest_doesNotReaskAfterRecreation_untilNextRequest() {
        val settings = unsavedSettings()
        val windowId = DetachedStreamWindow.newWindowId()
        var finished = 0
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            HelixTheme {
                Column {
                    DetachedStreamCloseGuard(settings, windowId) { finished++ }
                    if (settings.isOpen) SettingsPanel(dashboard, stream, settings)
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { DetachedStreamWindow.requestClose(windowId) }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertNull(settings.question)
        assertEquals(0, finished)

        restoration.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        assertNull(settings.question)
        assertEquals(0, finished)
        composeRule.onNodeWithText("Leave without saving?").assertDoesNotExist()
        assertTrue(settings.isOpen)
        assertEquals(TYPED, settings.draft(SettingsField.TERMIX))

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(windowId) }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        assertEquals(1, finished)
    }

    @Test
    fun pendingCloseRequest_beforeFirstComposition_asks_andNewSequenceAsksAgain() {
        val settings = unsavedSettings()
        val windowId = DetachedStreamWindow.newWindowId()
        DetachedStreamWindow.requestClose(windowId)
        var finished = 0
        showGuardAndSettings(settings, windowId) { finished++ }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertNull(settings.question)
        assertEquals(0, finished)

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(windowId) }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertEquals(0, finished)
    }

    @Test
    fun freshWindow_withNoPendingRequest_showsNoQuestion() {
        val settings = unsavedSettings()
        val windowId = DetachedStreamWindow.newWindowId()
        showGuardAndSettings(settings, windowId) {}
        composeRule.waitForIdle()
        assertNull(settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertDoesNotExist()
    }

    @Test
    fun recreationWhileLeaveQuestionOpen_keepsDraft_andDoesNotReopenByItself() {
        val settings = unsavedSettings()
        val windowId = DetachedStreamWindow.newWindowId()
        var finished = 0
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            HelixTheme {
                Column {
                    DetachedStreamCloseGuard(settings, windowId) { finished++ }
                    if (settings.isOpen) SettingsPanel(dashboard, stream, settings)
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { DetachedStreamWindow.requestClose(windowId) }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertExists()

        // Recreated before the user answers: the request stays recorded, the draft and window stay, and the
        // question does not reopen by itself.
        restoration.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        assertNull(settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertDoesNotExist()
        assertTrue(settings.isOpen)
        assertEquals(TYPED, settings.draft(SettingsField.TERMIX))
        assertEquals(0, finished)

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(windowId) }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertNull(settings.question)
        assertEquals(TYPED, settings.draft(SettingsField.TERMIX))
        assertEquals(0, finished)
    }

    @Test
    fun processDeath_clearsPendingRequest_andSavedHandledSequenceDoesNotBlockNewRequest() {
        val store = InMemoryDetachedWindowIdStore()
        DetachedStreamWindow.installStore(store)
        val settings = unsavedSettings()
        val windowId = DetachedStreamWindow.newWindowId()
        var finished = 0
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            HelixTheme {
                Column {
                    DetachedStreamCloseGuard(settings, windowId) { finished++ }
                    if (settings.isOpen) SettingsPanel(dashboard, stream, settings)
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { DetachedStreamWindow.requestClose(windowId) }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertNull(settings.question)

        // Process death drops the in-memory request flow and allocator state; only the saved instance state and the
        // durable mark carry over.
        composeRule.runOnIdle { DetachedStreamWindow.installStore(store) }
        restoration.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        assertNull(settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertDoesNotExist()
        assertTrue(settings.isOpen)
        assertEquals(TYPED, settings.draft(SettingsField.TERMIX))
        assertEquals(0, finished)

        // The new process's main window issues a new request for the restored window; the saved handled sequence
        // does not block it.
        composeRule.runOnIdle { DetachedStreamWindow.requestClose(windowId) }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Leave without saving?").assertExists()
        composeRule.onNodeWithText("Leave").performClick()
        composeRule.waitForIdle()
        assertEquals(1, finished)
    }

    @Test
    fun restoredWindowGuard_ignoresFreshWindowRequest_beforeAndAfterHandlingItsOwn() {
        val settings = unsavedSettings()
        val restoredId = DetachedStreamWindow.newWindowId() + 100L
        DetachedStreamWindow.attach(savedWindowId = restoredId)
        val freshId = DetachedStreamWindow.newWindowId()
        assertTrue(freshId > restoredId)
        var finished = 0
        showGuardAndSettings(settings, restoredId) { finished++ }
        composeRule.waitForIdle()
        composeRule.runOnIdle { DetachedStreamWindow.requestClose(freshId) }
        composeRule.waitForIdle()
        assertNull(settings.question)
        assertEquals(0, finished)

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(restoredId) }
        composeRule.waitForIdle()
        assertEquals(SettingsQuestion.LEAVE, settings.question)
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        assertNull(settings.question)

        composeRule.runOnIdle { DetachedStreamWindow.requestClose(freshId) }
        composeRule.waitForIdle()
        assertNull(settings.question)
        assertEquals(0, finished)
    }

    private fun unsavedSettings(): SettingsState = SettingsState().apply {
        open(SettingsSection.SERVERS)
        type(SettingsField.TERMIX, TYPED, saved = SAVED)
    }

    private fun showGuardAndSettings(settings: SettingsState, windowId: Long, onFinish: () -> Unit) {
        composeRule.setContent {
            HelixTheme {
                Column {
                    DetachedStreamCloseGuard(settings, windowId, onFinish)
                    if (settings.isOpen) SettingsPanel(dashboard, stream, settings)
                }
            }
        }
    }

    private companion object {
        const val TYPED = "https://new.example.com"
        const val SAVED = "https://old.example.com"
        const val RESTORED_ID = 5L
        const val LARGE_RESTORED_ID = 4_000L
    }
}
