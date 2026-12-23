package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Stable
import com.onyxlens.helix.core.api.WorkspaceTreeRepository
import com.onyxlens.helix.core.model.DockerComposeFile
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.SftpFileContent
import java.util.Base64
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
        if (it.readOnly || it.draft == text) return@updateEditor it
        // A save under way keeps its status; "Saved" and an old failure go away with the next change.
        val status = if (it.saving) it.status else EditorStatus.Idle
        it.copy(draft = text, typedIn = typedIn, askDiscard = false, status = status)
    }

    /** Writes the draft back. [apply] also brings a compose stack up with the new file. */
    fun save(apply: Boolean = false) {
        val page = state.value.page as? WorkspacePage.Editor ?: return
        if (page.saving || page.readOnly || page.savedText == null) return
        val text = page.draft
        state.updateEditor { it.copy(status = EditorStatus.Saving, askDiscard = false) }
        scope.launch {
            repo.write(page, text).exceptionOrNull()?.let { error ->
                state.updateSame(page) { it.copy(status = EditorStatus.Failed("Not saved. ${reasonOf(error)}")) }
                return@launch
            }
            val stackName = (page.target as? WorkspacePage.Target.Compose)?.stackName
            if (!apply || stackName == null) {
                state.updateSame(page) { it.copy(savedText = text, status = EditorStatus.Saved) }
                return@launch
            }
            state.updateSame(page) { it.copy(savedText = text, status = EditorStatus.Applying) }
            val error = repo.performStackAction(page.hostId, stackName, DockerStackAction.UP).exceptionOrNull()
            val status = if (error == null) {
                EditorStatus.Applied
            } else {
                EditorStatus.Failed("Saved, but not applied. ${reasonOf(error)}")
            }
            state.updateSame(page) { it.copy(status = status) }
        }
    }

    /** Back on a page. Text that is not saved is asked about first, and a save under way is waited for. */
    fun close() {
        val editor = state.value.page as? WorkspacePage.Editor
        when {
            editor?.saving == true -> Unit
            editor?.dirty == true && !editor.askDiscard -> state.updateEditor { it.copy(askDiscard = true) }
            // Back a second time means "no, stay": it must never be the way to lose the text.
            editor?.dirty == true -> keepEditing()
            else -> discard()
        }
    }

    fun keepEditing() = state.updateEditor { it.copy(askDiscard = false) }

    fun discard() = state.update { it.copy(page = null) }
}

private suspend fun WorkspaceTreeRepository.read(page: WorkspacePage.Editor): WorkspacePage.Editor =
    when (val target = page.target) {
        is WorkspacePage.Target.File -> readSftpFile(page.hostId, target.entry.path).map(page::opened)
        is WorkspacePage.Target.Compose -> getStackCompose(page.hostId, target.stackName).map(page::opened)
    }.getOrElse { page.copy(status = EditorStatus.Failed(reasonOf(it))) }

private fun WorkspacePage.Editor.opened(file: SftpFileContent): WorkspacePage.Editor {
    // Termix sends a file with control bytes as base64. Saved as it is, that would replace the file.
    val encoded = file.encoding.equals("base64", ignoreCase = true)
    val text = if (encoded) decodeBase64(file.content) else file.content
    val locked = when {
        encoded -> WorkspacePage.Locked.NOT_TEXT
        file.isTruncated -> WorkspacePage.Locked.CUT_SHORT
        else -> null
    }
    return copy(savedText = text, draft = text, locked = locked)
}

private fun decodeBase64(content: String): String =
    runCatching { String(Base64.getMimeDecoder().decode(content), Charsets.UTF_8) }.getOrDefault(content)

private fun WorkspacePage.Editor.opened(file: DockerComposeFile): WorkspacePage.Editor =
    if (file.managed == false && file.content.isBlank()) {
        copy(status = EditorStatus.Failed("Termix does not keep the compose file of this stack."))
    } else {
        copy(savedText = file.content, draft = file.content)
    }

private suspend fun WorkspaceTreeRepository.write(page: WorkspacePage.Editor, text: String): Result<Any> =
    when (val target = page.target) {
        is WorkspacePage.Target.File -> writeSftpFile(page.hostId, target.entry.path, text)
        is WorkspacePage.Target.Compose -> updateStackCompose(page.hostId, target.stackName, text)
    }

private fun MutableStateFlow<WorkspaceUiState>.updateEditor(
    transform: (WorkspacePage.Editor) -> WorkspacePage.Editor,
) = update { state ->
    (state.page as? WorkspacePage.Editor)?.let { state.copy(page = transform(it)) } ?: state
}

/** Changes the open editor only while it is still the one that [page] was. */
private fun MutableStateFlow<WorkspaceUiState>.updateSame(
    page: WorkspacePage.Editor,
    transform: (WorkspacePage.Editor) -> WorkspacePage.Editor,
) = updateEditor { if (page.sameTarget(it)) transform(it) else it }
