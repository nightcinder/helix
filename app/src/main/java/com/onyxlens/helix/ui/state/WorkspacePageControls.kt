package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Stable
import com.onyxlens.helix.core.api.WorkspaceTreeRepository
import com.onyxlens.helix.core.model.DockerComposeFile
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.EditableText
import com.onyxlens.helix.core.model.SftpFileContent
import com.onyxlens.helix.core.model.editable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope

private const val LOG_LINES = 200

/** Opens, saves and closes the one page that can lie over the Workspace lists. */
@Stable
class WorkspacePageControls internal constructor(
    private val repo: WorkspaceTreeRepository,
    private val state: MutableStateFlow<WorkspaceUiState>,
    private val scope: CoroutineScope,
    private val rows: RowActionRunner,
) {
    internal fun showLogs(page: WorkspacePage.Logs) {
        state.update { it.copy(page = page) }
        scope.launch {
            val result = repo.fetchContainerLogs(page.hostId, page.container.id, tail = LOG_LINES)
            val read = page.copy(text = result.getOrNull()?.logs, error = result.exceptionOrNull()?.let(::reasonOf))
            // Closed or replaced while it was loading: do not bring it back.
            state.update { if (it.page === page) it.copy(page = read) else it }
        }
    }

    internal fun openEditor(page: WorkspacePage.Editor) {
        state.update { it.copy(page = page) }
        scope.launch {
            val opened = repo.read(page)
            state.update { if (it.page === page) it.copy(page = opened) else it }
        }
    }

    /** Reads the open page again after it could not be read. */
    fun retry() {
        when (val page = state.value.page) {
            is WorkspacePage.Logs -> showLogs(WorkspacePage.Logs(page.hostId, page.container))
            is WorkspacePage.Editor ->
                if (page.savedText == null) openEditor(WorkspacePage.Editor(page.hostId, page.target))
            null -> Unit
        }
    }

    /** [typedIn] tells a field its own text apart from what was typed in another window. */
    fun edit(text: String, typedIn: Any? = null) = state.updateEditor {
        if (it.readOnly || it.status == EditorStatus.Checking || it.draft == text) return@updateEditor it
        // A save under way keeps its status; "Saved" and an old failure go away with the next change.
        val status = if (it.saving) it.status else EditorStatus.Idle
        it.copy(draft = text, typedIn = typedIn, askDiscard = false, leaving = false, status = status)
    }

    /**
     * Writes the draft back. [apply] also brings a compose stack up with it. Text that was not edited is not written,
     * because the file on the host may be newer. It is read again instead, so only what is on screen is applied.
     */
    fun save(apply: Boolean = false) {
        val page = state.value.page as? WorkspacePage.Editor ?: return
        val stackName = (page.target as? WorkspacePage.Target.Compose)?.stackName?.takeIf { apply }
        val somethingToDo = page.dirty || stackName != null
        if (!page.ready || !somethingToDo) return
        val first = if (page.dirty) EditorStatus.Saving else EditorStatus.Checking
        state.updateEditor { it.copy(status = first, askDiscard = false) }
        scope.launch {
            val problem = if (page.dirty) repo.writeProblem(page) else repo.newerOnHost(page)
            when {
                // The page stays, because it says what went wrong.
                problem != null -> state.updateSame(page) { problem(it).copy(leaving = false) }
                stackName == null ->
                    state.updateSame(page) { it.copy(savedText = page.draft).finished(EditorStatus.Saved) }
                // Only signing out takes the page away before this. Then nothing is applied any more.
                page.sameTarget(state.value.page) -> apply(page, stackName)
            }
            state.leaveIfAsked()
        }
    }

    private suspend fun apply(page: WorkspacePage.Editor, stackName: String) {
        state.updateSame(page) { it.copy(savedText = page.draft, status = EditorStatus.Applying) }
        val notApplied = if (page.dirty) "Saved, but not applied." else "Not applied."
        // Runs as an action of the stack's own row, which shows how it goes when the page is closed.
        val running = rows.start(RowKey(page.hostId, RowKey.Kind.STACK, stackName), RowVerb.APPLY) {
            repo.performStackAction(page.hostId, stackName, DockerStackAction.UP)
        }
        if (running == null) {
            // The row shows the other action, so only this page can say it.
            val busy = EditorStatus.Failed("$notApplied The stack is busy with another action.")
            state.updateSame(page) { it.copy(status = busy, leaving = false) }
            return
        }
        state.leaveIfAsked()
        val failure = running.await()
        state.updateSame(page) {
            when {
                // Opened again since, with a status of its own.
                it.status != EditorStatus.Applying -> it
                failure != null -> it.copy(status = EditorStatus.Failed("$notApplied ${reasonOf(failure)}"))
                else -> it.finished(EditorStatus.Applied)
            }
        }
    }

    /**
     * Back on a page. Text that is not saved is asked about first, and a save under way is waited for.
     * Applying can take minutes and the text is on the host by then, so that does not hold the page.
     */
    fun close() {
        val editor = state.value.page as? WorkspacePage.Editor
        when {
            editor?.holdsPage == true -> Unit
            editor?.dirty == true && !editor.askDiscard -> state.updateEditor { it.copy(askDiscard = true) }
            // Back a second time means "no, stay": it must never be the way to lose the text.
            editor?.dirty == true -> keepEditing()
            else -> discard()
        }
    }

    /**
     * Something else has to come in front, such as the alerts. Unlike Back it never answers the question about unsaved
     * text, and during a save it is remembered: the page goes when the text is safe, and stays when the save fails.
     */
    fun leave() {
        state.update { if (it.page is WorkspacePage.Editor) it else it.copy(page = null) }
        state.updateEditor { it.copy(leaving = true) }
        state.leaveIfAsked()
    }

    fun keepEditing() = state.updateEditor { it.copy(askDiscard = false) }

    fun discard() = state.update { it.copy(page = null) }
}

private suspend fun WorkspaceTreeRepository.read(page: WorkspacePage.Editor): WorkspacePage.Editor =
    when (val target = page.target) {
        is WorkspacePage.Target.File -> readSftpFile(page.hostId, target.entry.path).map(page::opened)
        is WorkspacePage.Target.Compose -> getStackCompose(page.hostId, target.stackName).map(page::opened)
    }.getOrElse { page.copy(status = EditorStatus.Failed(reasonOf(it))) }

private fun WorkspacePage.Editor.opened(file: SftpFileContent): WorkspacePage.Editor = opened(file.editable())

private fun WorkspacePage.Editor.opened(file: DockerComposeFile): WorkspacePage.Editor =
    if (file.managed == false && file.content.isBlank()) {
        copy(status = EditorStatus.Failed("Termix does not keep the compose file of this stack."))
    } else {
        opened(file.editable())
    }

private fun WorkspacePage.Editor.opened(file: EditableText): WorkspacePage.Editor =
    copy(savedText = file.text, draft = file.text, locked = file.lock)

private suspend fun WorkspaceTreeRepository.write(page: WorkspacePage.Editor, text: String): Result<Any> =
    when (val target = page.target) {
        is WorkspacePage.Target.File -> writeSftpFile(page.hostId, target.entry.path, text)
        is WorkspacePage.Target.Compose -> updateStackCompose(page.hostId, target.stackName, text)
    }

/** What the page becomes when its draft could not be written; null when it was. */
private suspend fun WorkspaceTreeRepository.writeProblem(
    page: WorkspacePage.Editor,
): ((WorkspacePage.Editor) -> WorkspacePage.Editor)? =
    write(page, page.draft).exceptionOrNull()?.let { error ->
        { it.copy(status = EditorStatus.Failed("Not saved. ${reasonOf(error)}")) }
    }

/** What the page becomes when the host no longer has its text, or cannot say; null when nothing changed. */
private suspend fun WorkspaceTreeRepository.newerOnHost(
    page: WorkspacePage.Editor,
): ((WorkspacePage.Editor) -> WorkspacePage.Editor)? {
    // No field typed the new text, so every field has to take it over.
    val now = read(page.copy(status = EditorStatus.Changed, typedIn = null))
    val failed = now.status as? EditorStatus.Failed
    return when {
        failed != null -> { open -> open.copy(status = EditorStatus.Failed("Not applied. ${failed.message}")) }
        now.savedText != page.savedText || now.readOnly -> { _ -> now }
        else -> null
    }
}

private fun MutableStateFlow<WorkspaceUiState>.updateEditor(
    transform: (WorkspacePage.Editor) -> WorkspacePage.Editor,
) = update { state ->
    (state.page as? WorkspacePage.Editor)?.let { state.copy(page = transform(it)) } ?: state
}

/** Carries out [WorkspacePageControls.leave], once no save holds the page. */
private fun MutableStateFlow<WorkspaceUiState>.leaveIfAsked() = update { state ->
    val editor = state.page as? WorkspacePage.Editor
    when {
        editor == null || !editor.leaving || editor.holdsPage -> state
        editor.dirty -> state.copy(page = editor.copy(leaving = false, askDiscard = true))
        else -> state.copy(page = null)
    }
}

/** Changes the open editor only while it is still the one that [page] was. */
private fun MutableStateFlow<WorkspaceUiState>.updateSame(
    page: WorkspacePage.Editor,
    transform: (WorkspacePage.Editor) -> WorkspacePage.Editor,
) = updateEditor { if (page.sameTarget(it)) transform(it) else it }
