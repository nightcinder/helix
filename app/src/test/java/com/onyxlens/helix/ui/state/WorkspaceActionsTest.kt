package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.model.DockerComposeFile
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.SftpFileContent
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TextLock
import com.onyxlens.helix.ui.FakeWorkspaceTreeRepository
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** What a row and an open page say while something happens to them. */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkspaceActionsTest {

    private val dispatcher = StandardTestDispatcher()
    private val repo = FakeWorkspaceTreeRepository()
    private lateinit var workspace: WorkspaceViewModel
    private val row = RowKey(HOST, RowKey.Kind.CONTAINER, "a")
    private val refused = TermixApiException.HttpError(httpStatus = 500, message = "port is taken")
    private val file = SftpEntry(name = "notes.md", path = "/notes.md")

    private val action get() = workspace.uiState.value.actions[row]
    private val editor get() = workspace.uiState.value.page as? WorkspacePage.Editor

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        workspace = WorkspaceViewModel(repo)
        workspace.selectHost(HOST)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a row is busy, then done for a moment, then back to normal`() = runTest(dispatcher) {
        advanceUntilIdle()
        val reply = CompletableDeferred<Unit>()
        repo.beforeReply = { reply.await() }
        workspace.performContainerAction("a", DockerContainerAction.RESTART)
        runCurrent()
        assertEquals(RowAction(RowVerb.RESTART, ActionPhase.BUSY), action)

        reply.complete(Unit)
        runCurrent()
        assertEquals(ActionPhase.DONE, action?.phase)
        advanceTimeBy(DONE_NOTE_MS + 1)
        assertNull(action)
    }

    @Test
    fun `a second press while a row is busy does nothing`() = runTest(dispatcher) {
        advanceUntilIdle()
        val reply = CompletableDeferred<Unit>()
        repo.beforeReply = { reply.await() }
        repeat(2) { workspace.performStackAction("core", DockerStackAction.RESTART) }
        runCurrent()
        assertEquals(1, repo.stackActions.size)
        reply.complete(Unit)
    }

    @Test
    fun `a failure stays on its row with the reason until the next refresh`() = runTest(dispatcher) {
        advanceUntilIdle()
        repo.failures = mapOf(HOST to refused)
        workspace.performContainerAction("a", DockerContainerAction.START)
        advanceUntilIdle()
        assertEquals(RowAction(RowVerb.START, ActionPhase.FAILED, "port is taken"), action)

        repo.failures = emptyMap()
        workspace.refresh()
        advanceUntilIdle()
        assertNull(action)
    }

    private fun containerIs(state: String) {
        repo._containersByHost.value = mapOf(HOST to listOf(DockerContainer(id = "a", name = "app", state = state)))
    }

    @Test
    fun `an answer that got lost is no failure when the containers show that it worked`() = runTest(dispatcher) {
        fun afterwards(verb: DockerContainerAction, state: String): RowAction? {
            containerIs(if (verb == DockerContainerAction.START) "exited" else "running")
            repo.failures = mapOf(HOST to refused)
            repo.beforeReply = { containerIs(state) }
            workspace.performContainerAction("a", verb)
            runCurrent()
            return action.also { advanceUntilIdle() }
        }
        advanceUntilIdle()
        assertEquals(ActionPhase.DONE, afterwards(DockerContainerAction.START, "running")?.phase)
        assertEquals(ActionPhase.DONE, afterwards(DockerContainerAction.STOP, "exited")?.phase)
        assertEquals(ActionPhase.FAILED, afterwards(DockerContainerAction.START, "exited")?.phase)
        assertEquals(ActionPhase.FAILED, afterwards(DockerContainerAction.STOP, "running")?.phase)
        assertEquals(ActionPhase.FAILED, afterwards(DockerContainerAction.STOP, "restarting")?.phase)
        assertEquals("cannot be seen", ActionPhase.FAILED, afterwards(DockerContainerAction.RESTART, "running")?.phase)
    }

    @Test
    fun `a failed action is not done because it was so before the press`() = runTest(dispatcher) {
        advanceUntilIdle()
        repo.failures = mapOf(HOST to refused)
        // The other window was faster.
        containerIs("exited")
        workspace.performContainerAction("a", DockerContainerAction.STOP)
        runCurrent()
        assertEquals(ActionPhase.FAILED, action?.phase)
    }

    @Test
    fun `a start that leaves nothing running says so until it runs`() = runTest(dispatcher) {
        containerIs("exited")
        advanceUntilIdle()
        workspace.performContainerAction("a", DockerContainerAction.START)
        advanceUntilIdle()
        assertEquals("not dropped after a moment", RowAction(RowVerb.START, ActionPhase.UNSEEN), action)
        workspace.refresh()
        advanceUntilIdle()
        assertNull("a refresh shows what is", action)
        workspace.performContainerAction("a", DockerContainerAction.START)
        advanceUntilIdle()
        assertEquals(ActionPhase.UNSEEN, action?.phase)
        containerIs("running")
        advanceUntilIdle()
        assertNull(action)

        workspace.performContainerAction("a", DockerContainerAction.START)
        runCurrent()
        assertEquals(ActionPhase.DONE, action?.phase)
        containerIs("exited")
        workspace.performContainerAction("a", DockerContainerAction.STOP)
        runCurrent()
        assertEquals("a stop wants it down", ActionPhase.DONE, action?.phase)
    }

    @Test
    fun `an old failed start does not come back when the container stops again`() = runTest(dispatcher) {
        containerIs("exited")
        advanceUntilIdle()
        repo.failures = mapOf(HOST to refused)
        workspace.performContainerAction("a", DockerContainerAction.START)
        advanceUntilIdle()
        assertEquals(ActionPhase.FAILED, action?.phase)
        containerIs("running")
        advanceUntilIdle()
        containerIs("exited")
        advanceUntilIdle()
        assertNull(action)

        // It runs all the time, so that says nothing about a stop that failed.
        containerIs("running")
        workspace.performContainerAction("a", DockerContainerAction.STOP)
        advanceUntilIdle()
        repo._containersByHost.value += (HOST + 1 to emptyList())
        advanceUntilIdle()
        assertEquals(ActionPhase.FAILED, action?.phase)
    }

    @Test
    fun `a reply after sign-out brings no row back`() = runTest(dispatcher) {
        advanceUntilIdle()
        val reply = CompletableDeferred<Unit>()
        repo.beforeReply = { reply.await() }
        repo.failures = mapOf(HOST to refused)
        workspace.performContainerAction("a", DockerContainerAction.START)
        runCurrent()
        repo.clearWorkspace()
        reply.complete(Unit)
        advanceUntilIdle()
        assertTrue(workspace.uiState.value.actions.isEmpty())
    }

    @Test
    fun `back on changed text asks first, and back again keeps the text`() = runTest(dispatcher) {
        workspace.openFile(file)
        advanceUntilIdle()
        workspace.pages.edit("changed")
        workspace.pages.close()
        assertEquals(true, editor?.askDiscard)
        workspace.pages.close()
        assertEquals(false, editor?.askDiscard)
        assertEquals("changed", editor?.draft)

        workspace.pages.close()
        workspace.pages.discard()
        assertNull(workspace.uiState.value.page)
        assertNull("nothing was written", repo.lastWrittenFile)
    }

    @Test
    fun `back on unchanged text closes at once`() = runTest(dispatcher) {
        workspace.openFile(file)
        advanceUntilIdle()
        workspace.pages.close()
        assertNull(workspace.uiState.value.page)
    }

    @Test
    fun `back does not close a page while it saves`() = runTest(dispatcher) {
        workspace.openFile(file)
        advanceUntilIdle()
        workspace.pages.edit("changed")
        val reply = CompletableDeferred<Unit>()
        repo.beforeReply = { reply.await() }
        workspace.pages.save()
        runCurrent()
        workspace.pages.close()
        assertEquals(EditorStatus.Saving, editor?.status)

        // Typed after the save started, so it is not part of what was saved.
        workspace.pages.edit("changed more")
        reply.complete(Unit)
        advanceUntilIdle()
        assertEquals("changed", editor?.savedText)
        assertEquals(true, editor?.dirty)
        assertEquals("not \"Saved\": the rest is not", EditorStatus.Idle, editor?.status)
    }

    @Test
    fun `leaving asks about changed text, and asking again does not answer it`() = runTest(dispatcher) {
        workspace.openFile(file)
        advanceUntilIdle()
        workspace.pages.edit("changed")
        workspace.pages.leave()
        workspace.pages.leave()
        assertEquals(true, editor?.askDiscard)
        assertEquals("changed", editor?.draft)

        workspace.pages.keepEditing()
        workspace.pages.close()
        workspace.pages.leave()
        assertEquals("the question came from Back", true, editor?.askDiscard)
    }

    @Test
    fun `leaving during a save waits for it, then closes the page`() = runTest(dispatcher) {
        val reply = saveThatWaits()
        workspace.pages.leave()
        assertEquals(EditorStatus.Saving, editor?.status)
        reply.complete(Unit)
        advanceUntilIdle()
        assertNull(workspace.uiState.value.page)
        assertEquals("changed", repo.lastWrittenFile?.third)
    }

    @Test
    fun `leaving during a save keeps text that came after it`() = runTest(dispatcher) {
        val typedFirst = saveThatWaits()
        workspace.pages.edit("changed more")
        workspace.pages.leave()
        typedFirst.complete(Unit)
        advanceUntilIdle()
        assertEquals("changed more", editor?.draft)
        assertEquals(true, editor?.askDiscard)
        workspace.pages.discard()

        // Typing on means that the user stays.
        val typedLast = saveThatWaits()
        workspace.pages.leave()
        workspace.pages.edit("changed more")
        typedLast.complete(Unit)
        advanceUntilIdle()
        assertEquals(false, editor?.askDiscard)
    }

    @Test
    fun `leaving during a save that fails shows why, and leaving again asks`() = runTest(dispatcher) {
        val reply = saveThatWaits()
        workspace.pages.leave()
        repo.failures = mapOf(HOST to refused)
        reply.complete(Unit)
        advanceUntilIdle()
        assertEquals(EditorStatus.Failed("Not saved. port is taken"), editor?.status)
        assertEquals(false, editor?.askDiscard)
        workspace.pages.leave()
        assertEquals(true, editor?.askDiscard)
    }

    @Test
    fun `leaving during the check of a file still applies it`() = runTest(dispatcher) {
        workspace.openCompose("core")
        advanceUntilIdle()
        val reply = CompletableDeferred<Unit>()
        repo.beforeReply = { reply.await() }
        workspace.pages.save(apply = true)
        runCurrent()
        assertEquals(EditorStatus.Checking, editor?.status)
        workspace.pages.leave()
        reply.complete(Unit)
        advanceUntilIdle()
        assertNull(workspace.uiState.value.page)
        assertEquals(1, repo.stackActions.size)
    }

    @Test
    fun `leaving keeps the page that says the busy stack could not be applied`() = runTest(dispatcher) {
        workspace.openCompose("core")
        advanceUntilIdle()
        val restart = CompletableDeferred<Unit>()
        repo.beforeReply = { restart.await() }
        workspace.performStackAction("core", DockerStackAction.RESTART)
        runCurrent()
        val check = CompletableDeferred<Unit>()
        repo.beforeReply = { check.await() }
        workspace.pages.save(apply = true)
        runCurrent()
        workspace.pages.leave()
        check.complete(Unit)
        runCurrent()

        val busy = EditorStatus.Failed("Not applied. The stack is busy with another action.")
        assertEquals(busy, editor?.status)
        restart.complete(Unit)
        advanceUntilIdle()
        assertEquals("it does not close later either", busy, editor?.status)
        assertEquals(listOf(DockerStackAction.RESTART), repo.stackActions.map { it.third })
    }

    /** An open file with "changed" on its way to the host until the returned reply completes. */
    private fun TestScope.saveThatWaits(): CompletableDeferred<Unit> {
        repo.beforeReply = {}
        workspace.openFile(file)
        advanceUntilIdle()
        workspace.pages.edit("changed")
        val reply = CompletableDeferred<Unit>()
        repo.beforeReply = { reply.await() }
        workspace.pages.save()
        runCurrent()
        return reply
    }

    @Test
    fun `a file that did not arrive whole cannot be saved over`() = runTest(dispatcher) {
        repo.fileIsTruncated = true
        workspace.openFile(file)
        advanceUntilIdle()
        assertEquals(true, editor?.readOnly)
        workspace.pages.edit("changed")
        workspace.pages.save()
        advanceUntilIdle()
        assertNull(repo.lastWrittenFile)
        assertEquals(false, editor?.dirty)
    }

    @Test
    fun `a file that is not text can be read but never saved as base64`() = runTest(dispatcher) {
        val log = "\u001b[32mok\u001b[0m"
        val encoded = Base64.getEncoder().encodeToString(log.toByteArray())
        repo.file = SftpFileContent(path = file.path, content = encoded, encoding = "base64")
        workspace.openFile(file)
        advanceUntilIdle()
        assertEquals(TextLock.NOT_TEXT, editor?.locked)
        assertEquals(log, editor?.draft)
        workspace.pages.edit("changed")
        workspace.pages.save()
        advanceUntilIdle()
        assertNull(repo.lastWrittenFile)
    }

    @Test
    fun `a file with replaced bytes cannot be saved over`() = runTest(dispatcher) {
        repo.file = SftpFileContent(path = file.path, content = "caf\uFFFD=1", encoding = "utf8")
        workspace.openFile(file)
        advanceUntilIdle()
        assertEquals(TextLock.NOT_TEXT, editor?.locked)
        workspace.pages.save()
        advanceUntilIdle()
        assertNull(repo.lastWrittenFile)
    }

    @Test
    fun `a stack whose file Termix does not keep opens no empty editor`() = runTest(dispatcher) {
        repo.compose = DockerComposeFile(stackName = "core", managed = false)
        workspace.openCompose("core")
        advanceUntilIdle()
        assertNull(editor?.savedText)
        assertTrue(editor?.status is EditorStatus.Failed)
    }

    @Test
    fun `the folder is loading until its own reply is here`() = runTest(dispatcher) {
        advanceUntilIdle()
        val reply = CompletableDeferred<Unit>()
        repo.beforeReply = { reply.await() }
        workspace.browseDirectory("/etc")
        runCurrent()
        assertTrue(workspace.uiState.value.filesLoading)
        reply.complete(Unit)
        advanceUntilIdle()
        assertEquals(false, workspace.uiState.value.filesLoading)
    }

    @Test
    fun `a refresh keeps the folder that was opened while it ran`() = runTest(dispatcher) {
        advanceUntilIdle()
        val docker = CompletableDeferred<Unit>()
        repo.beforeReply = { docker.await() }
        workspace.refresh()
        runCurrent()
        repo.beforeReply = {}
        workspace.browseDirectory("/etc")
        advanceUntilIdle()
        docker.complete(Unit)
        advanceUntilIdle()
        assertEquals("/etc", workspace.uiState.value.sftpCurrentPath)
        assertEquals(false, workspace.uiState.value.filesLoading)
    }

    @Test
    fun `a slow folder does not replace the one opened after it`() = runTest(dispatcher) {
        advanceUntilIdle()
        val slow = CompletableDeferred<Unit>()
        repo.beforeListing = { if (it == "/slow") slow.await() }
        workspace.browseDirectory("/slow")
        runCurrent()
        workspace.browseDirectory("/etc")
        advanceUntilIdle()
        slow.complete(Unit)
        advanceUntilIdle()
        assertEquals("/etc", workspace.uiState.value.sftpCurrentPath)
        assertNull(workspace.uiState.value.filesError)
    }

    @Test
    fun `trying again asks for the folder that did not open`() = runTest(dispatcher) {
        advanceUntilIdle()
        repo.lockedFolders = setOf("/locked")
        workspace.browseDirectory("/locked")
        advanceUntilIdle()
        assertEquals("permission denied", workspace.uiState.value.filesError)
        workspace.refresh()
        advanceUntilIdle()
        assertEquals("permission denied", workspace.uiState.value.filesError)

        val slow = CompletableDeferred<Unit>()
        repo.beforeListing = { slow.await() }
        workspace.browseDirectory("/etc")
        runCurrent()
        assertNull("an old reason is not shown for the next folder", workspace.uiState.value.filesError)
        slow.complete(Unit)
        workspace.browseDirectory("/locked")
        advanceUntilIdle()

        repo.lockedFolders = emptySet()
        workspace.refresh()
        advanceUntilIdle()
        assertEquals("/locked", workspace.uiState.value.sftpCurrentPath)
        assertNull(workspace.uiState.value.filesError)
    }

    @Test
    fun `an apply does not hold the page, and its row says how it ended`() = runTest(dispatcher) {
        workspace.openCompose("core")
        advanceUntilIdle()
        workspace.pages.edit("services: {}")
        val reply = CompletableDeferred<Unit>()
        repo.beforeReply = { reply.await() }
        workspace.pages.save(apply = true)
        runCurrent()
        val stack = RowKey(HOST, RowKey.Kind.STACK, "core")
        assertEquals(EditorStatus.Applying, editor?.status)
        assertEquals(ActionPhase.BUSY, workspace.uiState.value.actions[stack]?.phase)

        workspace.pages.close()
        assertNull(workspace.uiState.value.page)
        workspace.performStackAction("core", DockerStackAction.RESTART)
        runCurrent()
        assertEquals("the stack is busy", 1, repo.stackActions.size)

        repo.failures = mapOf(HOST to refused)
        reply.complete(Unit)
        advanceUntilIdle()
        assertNull(workspace.uiState.value.page)
        val failed = RowAction(RowVerb.APPLY, ActionPhase.FAILED, "port is taken")
        assertEquals(failed, workspace.uiState.value.actions[stack])
    }

    @Test
    fun `a busy stack is saved but not applied`() = runTest(dispatcher) {
        workspace.openCompose("core")
        advanceUntilIdle()
        val reply = CompletableDeferred<Unit>()
        repo.beforeReply = { reply.await() }
        workspace.performStackAction("core", DockerStackAction.PULL)
        workspace.pages.edit("services: {}")
        workspace.pages.save(apply = true)
        runCurrent()
        assertEquals("services: {}", editor?.savedText)
        assertTrue(editor?.status is EditorStatus.Failed)
        assertEquals(listOf(Triple(HOST, "core", DockerStackAction.PULL)), repo.stackActions)
        reply.complete(Unit)
    }

    @Test
    fun `save and apply writes the compose file and then brings the stack up`() = runTest(dispatcher) {
        workspace.openCompose("core")
        advanceUntilIdle()
        workspace.pages.edit("services: {}")
        workspace.pages.save(apply = true)
        advanceUntilIdle()
        assertEquals(Triple(HOST, "core", "services: {}"), repo.savedCompose)
        assertEquals(listOf(Triple(HOST, "core", DockerStackAction.UP)), repo.stackActions)
        assertEquals(EditorStatus.Applied, editor?.status)
    }

    @Test
    fun `applying unchanged text does not write it over a newer file`() = runTest(dispatcher) {
        workspace.openCompose("core")
        advanceUntilIdle()
        workspace.pages.save(apply = true)
        advanceUntilIdle()
        assertNull(repo.savedCompose)
        assertEquals(listOf(Triple(HOST, "core", DockerStackAction.UP)), repo.stackActions)
        assertEquals(EditorStatus.Applied, editor?.status)
    }

    @Test
    fun `a clean apply that cannot read the file, or finds no text, applies nothing`() = runTest(dispatcher) {
        workspace.openCompose("core")
        advanceUntilIdle()
        val opened = editor?.savedText
        repo.failures = mapOf(HOST to refused)
        workspace.pages.save(apply = true)
        advanceUntilIdle()
        assertEquals(EditorStatus.Failed("Not applied. port is taken"), editor?.status)
        assertEquals("the text stays", opened, editor?.draft)

        repo.failures = emptyMap()
        repo.compose = DockerComposeFile(stackName = "core", managed = false)
        workspace.pages.save(apply = true)
        advanceUntilIdle()
        assertTrue(editor?.status is EditorStatus.Failed)

        repo.compose = DockerComposeFile(stackName = "core", content = "caf\uFFFD")
        workspace.pages.save(apply = true)
        advanceUntilIdle()
        assertEquals(TextLock.NOT_TEXT, editor?.locked)
        assertTrue(repo.stackActions.isEmpty())
    }

    @Test
    fun `typing, back and a second press wait while the file is checked`() = runTest(dispatcher) {
        workspace.openCompose("core")
        advanceUntilIdle()
        val opened = editor?.draft
        val reply = CompletableDeferred<Unit>()
        repo.beforeReply = { reply.await() }
        workspace.pages.save(apply = true)
        runCurrent()
        assertEquals(EditorStatus.Checking, editor?.status)
        workspace.pages.edit("typed")
        workspace.pages.close()
        workspace.pages.save(apply = true)
        reply.complete(Unit)
        advanceUntilIdle()
        assertEquals(opened, editor?.draft)
        assertEquals(EditorStatus.Applied, editor?.status)
        assertEquals(1, repo.stackActions.size)
    }

    @Test
    fun `a clean apply on a busy stack does not say saved`() = runTest(dispatcher) {
        workspace.openCompose("core")
        advanceUntilIdle()
        val pull = CompletableDeferred<Unit>()
        repo.beforeReply = { pull.await() }
        workspace.performStackAction("core", DockerStackAction.PULL)
        runCurrent()
        repo.beforeReply = {}
        workspace.pages.save(apply = true)
        runCurrent()
        assertEquals(
            EditorStatus.Failed("Not applied. The stack is busy with another action."),
            editor?.status,
        )
        pull.complete(Unit)
    }

    @Test
    fun `a sign-out during the check applies nothing`() = runTest(dispatcher) {
        workspace.openCompose("core")
        advanceUntilIdle()
        val reply = CompletableDeferred<Unit>()
        repo.beforeReply = { reply.await() }
        workspace.pages.save(apply = true)
        runCurrent()
        repo.clearWorkspace()
        reply.complete(Unit)
        advanceUntilIdle()
        assertTrue(repo.stackActions.isEmpty())
        assertNull(workspace.uiState.value.page)
    }

    @Test
    fun `a plain save does not touch the stack`() = runTest(dispatcher) {
        workspace.openCompose("core")
        advanceUntilIdle()
        workspace.pages.edit("services: {}")
        workspace.pages.save()
        advanceUntilIdle()
        assertEquals(EditorStatus.Saved, editor?.status)
        assertTrue(repo.stackActions.isEmpty())
    }

    @Test
    fun `a compose file that cannot be read can be asked for again`() = runTest(dispatcher) {
        advanceUntilIdle()
        repo.failures = mapOf(HOST to refused)
        workspace.openCompose("core")
        advanceUntilIdle()
        assertEquals(EditorStatus.Failed("port is taken"), editor?.status)
        repo.failures = emptyMap()
        workspace.pages.retry()
        advanceUntilIdle()
        assertNotNull(editor?.savedText)
        assertEquals(EditorStatus.Idle, editor?.status)
    }

    @Test
    fun `a page closed while it loads stays closed`() = runTest(dispatcher) {
        advanceUntilIdle()
        val reply = CompletableDeferred<Unit>()
        repo.beforeReply = { reply.await() }
        workspace.viewContainerLogs(DockerContainer(id = "a", name = "grafana"))
        runCurrent()
        workspace.pages.close()
        reply.complete(Unit)
        advanceUntilIdle()
        assertNull(workspace.uiState.value.page)
    }

    private companion object {
        const val HOST = 1L
    }
}
