package com.onyxlens.helix.ui.snippets

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.onyxlens.helix.core.api.HomelabRepository
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.SnippetExecutionResult
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.TermixSnippet
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.terminal.TerminalBufferRegistry
import com.onyxlens.helix.ui.FakeAuthManager
import com.onyxlens.helix.ui.FakeClipboardBridge
import com.onyxlens.helix.ui.FakeHomelabRepository
import com.onyxlens.helix.ui.FakeMoonlightStreamClient
import com.onyxlens.helix.ui.FakeSpatialProbe
import com.onyxlens.helix.ui.FakeTerminalTransport
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import com.onyxlens.helix.ui.dashboard.DashboardScreen
import com.onyxlens.helix.ui.layout.CockpitLayoutManager
import com.onyxlens.helix.ui.layout.CockpitLayoutMode
import com.onyxlens.helix.ui.layout.CockpitLayoutStore
import com.onyxlens.helix.ui.layout.LocalCockpitLayoutManager
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.SnippetRun
import com.onyxlens.helix.ui.state.SnippetsState
import com.onyxlens.helix.ui.state.SpatialViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.state.TerminalViewModel
import com.onyxlens.helix.ui.state.TreeViewModel
import com.onyxlens.helix.ui.state.WorkspaceViewModel
import com.onyxlens.helix.ui.theme.HelixTheme
import com.onyxlens.helix.ui.tree.TabKind
import com.onyxlens.helix.ui.tree.contentTab
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Table-driven checks for the Snippets page: search, picked host, run, output and failure handling. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h900dp")
class SnippetsStateTableTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val core = TermixHost(id = 1L, name = "core", ip = "192.0.2.10")
    private val nas = TermixHost(id = 2L, name = "nas", ip = "192.0.2.20")
    private val lab = TermixHost(id = 3L, name = "lab", ip = "192.0.2.30")
    private val disk = TermixSnippet(id = 1L, name = "Disk space", command = "df -h /", description = "Root usage")
    private val logs = TermixSnippet(id = 2L, name = "Recent logs", command = "journalctl", tags = listOf("ops"))

    private val state = SnippetsState()
    private var hosts by mutableStateOf(listOf(core, nas))
    private var snippets by mutableStateOf(listOf(disk, logs))
    private var firstHostId by mutableStateOf<Long?>(core.id)
    private var run by mutableStateOf<SnippetRun>(SnippetRun.Idle)
    private val runs = mutableListOf<Pair<Long, Long>>()

    private fun answered(result: SnippetExecutionResult) = SnippetRun.Answered(id = 1L, result = result)

    private fun failed(reason: String) = SnippetRun.Failed(id = 2L, snippetId = 2L, hostId = 1L, reason = reason)

    private fun showScreen() {
        composeRule.setContent {
            HelixTheme {
                SnippetsScreen(
                    state = state,
                    snippets = snippets,
                    hosts = hosts,
                    firstHostId = firstHostId,
                    run = run,
                    onExecuteSnippet = { s, h -> runs += s to h },
                    onDismissOutput = { run = SnippetRun.Idle },
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun snippetsState_tracksPickAndClose() {
        val s = SnippetsState()
        assertNull(s.hostId)

        s.beginWith(core.id)
        assertEquals(core.id, s.hostId)
        s.beginWith(nas.id)
        assertEquals("beginWith never moves the host", core.id, s.hostId)

        s.askHostFor(disk.id)
        assertEquals(disk.id, s.asksHostFor)
        s.pick(nas.id)
        assertEquals(nas.id, s.hostId)
        assertNull(s.asksHostFor)

        s.query = "df"
        s.reset()
        assertEquals("", s.query)
        assertNull(s.hostId)
        assertNull(s.asksHostFor)
    }

    @Test
    fun run_onlyEverTargetsTheHostShownAsSelected() {
        data class Case(
            val label: String,
            val setupHosts: List<TermixHost>,
            val pick: Long?,
            val first: Long?,
            val expectedRun: Pair<Long, Long>?,
            val expectedQuestion: Boolean,
        )
        val cases = listOf(
            Case("default host", listOf(core, nas), null, core.id, disk.id to core.id, false),
            Case("picked host", listOf(core, nas), nas.id, core.id, disk.id to nas.id, false),
            Case("firstHostId missing from list", listOf(core), null, lab.id, null, true),
            Case("picked host disappeared", listOf(core), nas.id, core.id, null, true),
            Case("no hosts at all", emptyList(), core.id, core.id, null, false),
        )
        var currentState by mutableStateOf(SnippetsState())
        var currentHosts by mutableStateOf(emptyList<TermixHost>())
        var currentFirst by mutableStateOf<Long?>(null)
        composeRule.setContent {
            HelixTheme {
                SnippetsScreen(
                    state = currentState,
                    snippets = listOf(disk),
                    hosts = currentHosts,
                    firstHostId = currentFirst,
                    run = SnippetRun.Idle,
                    onExecuteSnippet = { s, h -> runs += s to h },
                )
            }
        }
        cases.forEach { c ->
            composeRule.runOnIdle {
                val local = SnippetsState()
                if (c.pick != null) local.pick(c.pick)
                runs.clear()
                currentState = local
                currentHosts = c.setupHosts
                currentFirst = c.first
            }
            composeRule.waitForIdle()
            if (c.setupHosts.isNotEmpty()) {
                composeRule.onNodeWithText("Run").assertIsEnabled().performClick()
                composeRule.waitForIdle()
            } else {
                composeRule.onNodeWithText("Run").assertIsNotEnabled()
            }
            assertEquals(c.label, listOfNotNull(c.expectedRun), runs.toList())
            if (c.expectedQuestion) {
                composeRule.onNodeWithText("Choose a host for Disk space").assertIsDisplayed()
            } else {
                composeRule.onNodeWithText("Choose a host for Disk space").assertDoesNotExist()
            }
        }
    }

    @Test
    fun search_matchesDescriptionAndBlankOutputShowsNoOutput() {
        assertEquals(listOf(disk), matchingSnippets(listOf(disk, logs), "root usage"))
        run = answered(SnippetExecutionResult(snippetId = 1L, hostId = 1L, success = true, stdout = "   "))
        showScreen()
        composeRule.onNodeWithText("Disk space finished on core").assertIsDisplayed()
        composeRule.onNodeWithText("No output").assertIsDisplayed()
    }

    @Test
    fun eachRun_replacesWhatTheOneBeforeShowed() {
        run = answered(SnippetExecutionResult(snippetId = 1L, hostId = 1L, success = true, stdout = "old ok"))
        showScreen()
        composeRule.onNodeWithText("old ok").assertIsDisplayed()

        // Start snippet 2; while loading, Run is disabled so a double tap cannot re-run.
        composeRule.onAllNodesWithText("Run")[1].performClick()
        run = SnippetRun.Running(id = 2L, snippetId = 2L, hostId = 1L)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Run").assertCountEquals(2)[0].assertIsNotEnabled()
        composeRule.onAllNodesWithText("Run")[1].assertIsNotEnabled()

        // Snippet 2 finishes with a failure.
        run = failed("Snippet execution failed: timeout")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Snippet execution failed: timeout").assertIsDisplayed()
        composeRule.onNodeWithText("old ok").assertDoesNotExist()

        // Starting snippet 1 again and succeeding replaces the failure cleanly.
        composeRule.onAllNodesWithText("Run")[0].performClick()
        run = answered(SnippetExecutionResult(snippetId = 1L, hostId = 1L, success = true, stdout = "fresh ok"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("fresh ok").assertIsDisplayed()
        composeRule.onNodeWithText("Snippet execution failed: timeout").assertDoesNotExist()
    }

    @Test
    fun missingHostQuestion_clearsWhenHostReturns() {
        hosts = listOf(core, nas)
        showScreen()
        composeRule.onNodeWithText("nas").performClick()
        hosts = listOf(core)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("core").assertIsNotSelected()
        composeRule.onAllNodesWithText("Run")[0].performClick()
        composeRule.onNodeWithText("Choose a host for Disk space").assertIsDisplayed()

        hosts = listOf(core, nas)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Choose a host for Disk space").assertDoesNotExist()
        composeRule.onNodeWithText("nas").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w1200dp-h900dp")
    fun treeSnippetsTab_afterFailedRun_hidesPreviousOutputAndShowsError() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var failNext = false
        val homelab = FakeHomelabRepository().apply {
            _hosts.value = listOf(core, nas)
            _snippets.value = listOf(disk, logs)
        }
        val repo = object : HomelabRepository by homelab {
            override suspend fun executeSnippet(
                snippetId: Long,
                hostId: Long,
                resolveSecretsFirst: Boolean,
            ): Result<SnippetExecutionResult> = if (failNext) {
                Result.failure(RuntimeException("connection lost"))
            } else {
                homelab.executeSnippet(snippetId, hostId, resolveSecretsFirst)
            }
        }
        val detector = DisplayBackendDetector(FakeSpatialProbe())
        val dashboard = DashboardViewModel(
            authManager = FakeAuthManager().apply { _sessionState.value = AuthSessionState(isAuthenticated = true) },
            repository = repo,
            displayBackendDetector = detector,
        )
        val tree = TreeViewModel(FakeWorkspaceTreeRepository())
        tree.openTab(contentTab(TabKind.SNIPPETS))
        val layout = CockpitLayoutManager(TreeStore, scope)
        val terminal = TerminalViewModel(
            FakeTerminalTransport(),
            FakeWorkspaceTreeRepository(),
            TerminalBufferRegistry(scope),
        )
        val workspace = WorkspaceViewModel(FakeWorkspaceTreeRepository())
        val stream = StreamViewModel(FakeMoonlightStreamClient(), FakeClipboardBridge())
        val spatial = SpatialViewModel(detector)
        try {
            composeRule.setContent {
                HelixTheme {
                    CompositionLocalProvider(LocalCockpitLayoutManager provides layout) {
                        DashboardScreen(
                            viewModel = dashboard,
                            terminalViewModel = terminal,
                            workspaceViewModel = workspace,
                            streamViewModel = stream,
                            spatialViewModel = spatial,
                            treeViewModel = tree,
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.onNode(
                hasText("nas") and isSelectable() and
                    SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox),
            ).performClick()
            composeRule.onAllNodesWithText("Run")[0].performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Disk space finished on nas").assertIsDisplayed()

            failNext = true
            composeRule.onAllNodesWithText("Run")[1].performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Disk space finished on nas").assertDoesNotExist()
            composeRule.onNodeWithText("Snippet execution failed: connection lost").assertIsDisplayed()
        } finally {
            scope.cancel()
        }
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun repositoryLoadingCompletion_doesNotClearInFlightSnippetLoading() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val gate = CompletableDeferred<Unit>()
            val homelab = FakeHomelabRepository().apply {
                _hosts.value = listOf(core)
                _snippets.value = listOf(disk)
            }
            val repo = object : HomelabRepository by homelab {
                override suspend fun executeSnippet(
                    snippetId: Long,
                    hostId: Long,
                    resolveSecretsFirst: Boolean,
                ): Result<SnippetExecutionResult> {
                    gate.await()
                    return homelab.executeSnippet(snippetId, hostId, resolveSecretsFirst)
                }
            }
            val vm = DashboardViewModel(
                authManager = FakeAuthManager(),
                repository = repo,
                displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
            )
            vm.executeSnippet(disk.id, core.id)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isLoading)

            homelab._isLoading.value = true
            advanceUntilIdle()
            homelab._isLoading.value = false
            advanceUntilIdle()
            assertTrue("snippet is still running", vm.uiState.value.isLoading)
            gate.complete(Unit)
            advanceUntilIdle()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun secondRunWhileRunning_isIgnored() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val gate = CompletableDeferred<Unit>()
            val calls = mutableListOf<Pair<Long, Long>>()
            val homelab = FakeHomelabRepository()
            val repo = object : HomelabRepository by homelab {
                override suspend fun executeSnippet(
                    snippetId: Long,
                    hostId: Long,
                    resolveSecretsFirst: Boolean,
                ): Result<SnippetExecutionResult> {
                    calls += snippetId to hostId
                    gate.await()
                    return homelab.executeSnippet(snippetId, hostId, resolveSecretsFirst)
                }
            }
            val vm = DashboardViewModel(
                authManager = FakeAuthManager(),
                repository = repo,
                displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
            )
            vm.executeSnippet(disk.id, core.id)
            vm.executeSnippet(logs.id, nas.id)
            advanceUntilIdle()
            assertEquals(listOf(disk.id to core.id), calls)
            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(disk.id, vm.uiState.value.lastSnippetOutput?.snippetId)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun failedRun_neverResurrectsPreviousOutputOnClearRefreshOrLeave() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            var failNext = false
            val homelab = FakeHomelabRepository().apply {
                _hosts.value = listOf(core)
                _snippets.value = listOf(disk, logs)
            }
            val repo = object : HomelabRepository by homelab {
                override suspend fun executeSnippet(
                    snippetId: Long,
                    hostId: Long,
                    resolveSecretsFirst: Boolean,
                ): Result<SnippetExecutionResult> = if (failNext) {
                    Result.failure(RuntimeException("timeout"))
                } else {
                    Result.success(
                        SnippetExecutionResult(
                            snippetId = snippetId,
                            hostId = hostId,
                            success = true,
                            stdout = "old ok",
                        ),
                    )
                }
            }
            val vm = DashboardViewModel(
                authManager = FakeAuthManager(),
                repository = repo,
                displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
            )
            vm.executeSnippet(disk.id, core.id)
            advanceUntilIdle()
            assertEquals("old ok", vm.uiState.value.lastSnippetOutput?.stdout)

            failNext = true
            vm.executeSnippet(logs.id, core.id)
            advanceUntilIdle()
            assertNull(vm.uiState.value.lastSnippetOutput)
            assertTrue(vm.uiState.value.snippetRun is SnippetRun.Failed)

            vm.clearError()
            assertNull(vm.uiState.value.lastSnippetOutput)
            assertTrue(vm.uiState.value.snippetRun is SnippetRun.Failed)

            vm.refreshHomelabData()
            advanceUntilIdle()
            assertNull(vm.uiState.value.lastSnippetOutput)
            assertTrue(vm.uiState.value.snippetRun is SnippetRun.Failed)

            vm.snippets.reset()
            assertNull(vm.uiState.value.lastSnippetOutput)

            vm.clearSnippetOutput()
            assertEquals(SnippetRun.Idle, vm.uiState.value.snippetRun)
            assertNull(vm.uiState.value.lastSnippetOutput)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun staleAnswerFromEarlierRun_isIgnoredAfterNewerRunStarted() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val firstGate = CompletableDeferred<Unit>()
            val auth = FakeAuthManager().apply {
                _sessionState.value = AuthSessionState(isAuthenticated = true, username = "alice")
            }
            val homelab = FakeHomelabRepository()
            val repo = object : HomelabRepository by homelab {
                override suspend fun executeSnippet(
                    snippetId: Long,
                    hostId: Long,
                    resolveSecretsFirst: Boolean,
                ): Result<SnippetExecutionResult> = if (snippetId == disk.id) {
                    withContext(NonCancellable) { firstGate.await() }
                    Result.success(
                        SnippetExecutionResult(
                            snippetId = disk.id,
                            hostId = hostId,
                            success = true,
                            stdout = "stale",
                        ),
                    )
                } else {
                    Result.success(
                        SnippetExecutionResult(
                            snippetId = logs.id,
                            hostId = hostId,
                            success = true,
                            stdout = "fresh",
                        ),
                    )
                }
            }
            val vm = DashboardViewModel(
                authManager = auth,
                repository = repo,
                displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
            )
            advanceUntilIdle()
            vm.executeSnippet(disk.id, core.id)
            advanceUntilIdle()

            // Account switches while run 1 is still in flight; run 2 starts and finishes.
            auth._sessionState.value = AuthSessionState(isAuthenticated = true, username = "bob")
            advanceUntilIdle()
            assertEquals(SnippetRun.Idle, vm.uiState.value.snippetRun)

            vm.executeSnippet(logs.id, nas.id)
            advanceUntilIdle()
            assertEquals("fresh", vm.uiState.value.lastSnippetOutput?.stdout)

            // Late answer from run 1 arrives and must be ignored.
            firstGate.complete(Unit)
            advanceUntilIdle()
            assertEquals("fresh", vm.uiState.value.lastSnippetOutput?.stdout)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun signOutOrAnotherAccountDuringRun_forgetsRunAndEmptiesPage() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val gate = CompletableDeferred<Unit>()
            val auth = FakeAuthManager().apply {
                _sessionState.value = AuthSessionState(isAuthenticated = true, username = "alice")
            }
            val homelab = FakeHomelabRepository().apply {
                _hosts.value = listOf(core)
                _snippets.value = listOf(disk)
            }
            val repo = object : HomelabRepository by homelab {
                override suspend fun executeSnippet(
                    snippetId: Long,
                    hostId: Long,
                    resolveSecretsFirst: Boolean,
                ): Result<SnippetExecutionResult> {
                    withContext(NonCancellable) { gate.await() }
                    return Result.success(
                        SnippetExecutionResult(
                            snippetId = snippetId,
                            hostId = hostId,
                            success = true,
                            stdout = "secret",
                        ),
                    )
                }
            }
            val vm = DashboardViewModel(
                authManager = auth,
                repository = repo,
                displayBackendDetector = DisplayBackendDetector(FakeSpatialProbe()),
            )
            advanceUntilIdle()
            vm.snippets.pick(core.id)
            vm.executeSnippet(disk.id, core.id)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.snippetRun is SnippetRun.Running)

            auth._sessionState.value = AuthSessionState(isAuthenticated = false)
            advanceUntilIdle()
            assertEquals(SnippetRun.Idle, vm.uiState.value.snippetRun)
            assertEquals("the lists belong to the repository", listOf(core.id), vm.uiState.value.hosts.map { it.id })
            assertNull(vm.snippets.hostId)

            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(SnippetRun.Idle, vm.uiState.value.snippetRun)
            assertNull(vm.uiState.value.lastSnippetOutput)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun dismissOutput_hidesResultCard() {
        run = answered(SnippetExecutionResult(snippetId = 1L, hostId = 1L, success = true, stdout = "done"))
        showScreen()
        composeRule.onNodeWithContentDescription("Dismiss snippet output").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("done").assertDoesNotExist()
    }

    private object TreeStore : CockpitLayoutStore {
        override suspend fun read(): CockpitLayoutMode = CockpitLayoutMode.TREE
        override suspend fun write(mode: CockpitLayoutMode) = Unit
    }
}
