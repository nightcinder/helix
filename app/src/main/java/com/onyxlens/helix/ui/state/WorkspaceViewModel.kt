package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.onyxlens.helix.core.api.WorkspaceTreeRepository
import com.onyxlens.helix.core.model.DockerActionResult
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.SftpEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class WorkspaceUiState(
    val selectedHostId: Long? = null,
    val stacks: List<DockerStack> = emptyList(),
    val containers: List<DockerContainer> = emptyList(),
    val sftpCurrentPath: String = "/",
    val sftpEntries: List<SftpEntry> = emptyList(),
    val isLoading: Boolean = false,
    /** Why [selectedHostId] has no containers to show; a failure of any other host is never put here. */
    val errorMessage: String? = null,
    /** Why the folder of [selectedHostId] could not be listed. */
    val filesError: String? = null,
    /** What the last action on each container or stack is doing. Kept for every host, so leaving a host loses nothing. */
    val actions: Map<RowKey, RowAction> = emptyMap(),
    /** Logs or an editor, drawn over the hosts and their detail. */
    val page: WorkspacePage? = null,
)

/** A container ([id] is its id) or a stack ([id] is its name) on one host. */
@Immutable
data class RowKey(val hostId: Long, val kind: Kind, val id: String) {
    enum class Kind { CONTAINER, STACK }
}

/** [failed] reads after the name of the thing: "grafana did not start". */
enum class RowVerb(val busy: String, val done: String, val failed: String) {
    START("starting", "running again", "did not start"),
    STOP("stopping", "stopped", "did not stop"),
    RESTART("restarting", "running again", "did not restart"),
    PULL("pulling", "up to date", "did not pull"),
    TAKE_DOWN("stopping", "taken down", "did not stop"),
}

enum class ActionPhase { BUSY, DONE, FAILED }

@Immutable
data class RowAction(val verb: RowVerb, val phase: ActionPhase, val reason: String? = null)

private fun DockerContainerAction.verb(): RowVerb = when (this) {
    DockerContainerAction.START, DockerContainerAction.UNPAUSE -> RowVerb.START
    DockerContainerAction.RESTART -> RowVerb.RESTART
    else -> RowVerb.STOP
}

private fun DockerStackAction.verb(): RowVerb = when (this) {
    DockerStackAction.UP -> RowVerb.START
    DockerStackAction.DOWN -> RowVerb.TAKE_DOWN
    DockerStackAction.RESTART -> RowVerb.RESTART
    DockerStackAction.PULL -> RowVerb.PULL
}

/** A page keeps the host it was opened from: Save and Try again go back there whatever is selected by then. */
@Immutable
sealed interface WorkspacePage {
    val hostId: Long
    val title: String

    data class Logs(
        override val hostId: Long,
        val container: DockerContainer,
        /** Null until the logs are here. */
        val text: String? = null,
        val error: String? = null,
    ) : WorkspacePage {
        override val title: String get() = container.displayName
    }

    data class Editor(
        override val hostId: Long,
        val target: Target,
        /** The text on the host as far as Helix knows; null until it is read. */
        val savedText: String? = null,
        val draft: String = "",
        /** Only the start of the file was sent, so saving it would cut the rest off. */
        val readOnly: Boolean = false,
        val status: EditorStatus = EditorStatus.Idle,
        val askDiscard: Boolean = false,
    ) : WorkspacePage {
        val dirty: Boolean get() = savedText != null && draft != savedText
        val saving: Boolean get() = status == EditorStatus.Saving || status == EditorStatus.Applying
        override val title: String
            get() = when (target) {
                is Target.File -> target.entry.name
                is Target.Compose -> target.stackName
            }

        /** The same file on the same host, whatever was typed or saved since. */
        fun sameTarget(other: WorkspacePage?): Boolean =
            other is Editor && other.hostId == hostId && other.target == target
    }

    sealed interface Target {
        data class File(val entry: SftpEntry) : Target
        data class Compose(val stackName: String) : Target
    }
}

@Immutable
sealed interface EditorStatus {
    data object Idle : EditorStatus
    data object Saving : EditorStatus
    data object Applying : EditorStatus
    data object Saved : EditorStatus
    data object Applied : EditorStatus
    data class Failed(val message: String) : EditorStatus
}

/** Empty-state text for the Docker list; a load failure must not read as "no containers". */
fun dockerEmptyStateMessage(errorMessage: String?): String =
    if (errorMessage.isNullOrBlank()) {
        "No Docker stacks or containers found for this host."
    } else {
        "Could not load Docker containers: $errorMessage"
    }

/** Selects [hostId] together with its own lists, so the state never pairs one host with another host's data. */
private fun WorkspaceUiState.withListsOf(hostId: Long?, repo: WorkspaceTreeRepository): WorkspaceUiState = copy(
    selectedHostId = hostId,
    stacks = repo.stacksByHost.value[hostId].orEmpty(),
    containers = repo.containersByHost.value[hostId].orEmpty(),
    sftpEntries = repo.sftpEntriesByHost.value[hostId].orEmpty(),
    sftpCurrentPath = repo.sftpCurrentPathByHost.value[hostId] ?: "/",
)

private fun reasonOf(error: Throwable): String = userFacingErrorMessage(error) ?: "No reason given"

/** How long "running again" stays on a row before it goes back to its name. */
internal const val DONE_NOTE_MS = 2_600L

private const val LOG_LINES = 200

@Stable
class WorkspaceViewModel(
    private val workspaceRepo: WorkspaceTreeRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(WorkspaceUiState())
    val uiState: StateFlow<WorkspaceUiState> = _uiState.asStateFlow()

    init {
        observeWorkspaceData()
    }

    private fun observeWorkspaceData() {
        viewModelScope.launch {
            combine(
                workspaceRepo.stacksByHost,
                workspaceRepo.containersByHost,
                workspaceRepo.sftpEntriesByHost,
                workspaceRepo.sftpCurrentPathByHost,
            ) { _, _, _, _ -> }.collect {
                _uiState.update { it.withListsOf(it.selectedHostId, workspaceRepo) }
            }
        }
        viewModelScope.launch {
            // An open page holds its own copy of a file or log.
            workspaceRepo.workspaceClears.drop(1).collect { _uiState.value = WorkspaceUiState() }
        }
    }

    /** Applies a reply for [hostId] only while that host is still the selected one. */
    private fun updateIfSelected(hostId: Long, transform: (WorkspaceUiState) -> WorkspaceUiState) {
        _uiState.update { if (it.selectedHostId == hostId) transform(it) else it }
    }

    fun selectHost(hostId: Long) {
        _uiState.update {
            // A page that is still loading, or that only shows logs, belongs to the host that is being left.
            // An editor stays: it may hold text that is not saved yet.
            val page = it.page.takeIf { page -> page?.hostId == hostId || (page as? WorkspacePage.Editor)?.savedText != null }
            it.withListsOf(hostId, workspaceRepo).copy(errorMessage = null, filesError = null, page = page)
        }
        load(hostId, path = "/")
    }

    /** Reads the containers and the open folder again. */
    fun refresh() {
        val state = _uiState.value
        // What is on screen after this is the state now, so an old failure no longer says anything.
        _uiState.update {
            it.copy(actions = it.actions.filterNot { (key, action) ->
                key.hostId == state.selectedHostId && action.phase == ActionPhase.FAILED
            })
        }
        load(state.selectedHostId ?: return, state.sftpCurrentPath)
    }

    private fun load(hostId: Long, path: String) {
        updateIfSelected(hostId) { it.copy(isLoading = true) }
        viewModelScope.launch {
            // Each failure comes from its own reply: the repository's lastError does not say which host it is for.
            workspaceRepo.connectHostWorkspace(hostId)
            val dockerError = workspaceRepo.refreshDockerTree(hostId).exceptionOrNull()?.let(::reasonOf)
            updateIfSelected(hostId) { it.copy(errorMessage = dockerError, isLoading = false) }
            val files = workspaceRepo.browseSftpDirectory(hostId, path)
            updateIfSelected(hostId) { it.copy(filesError = files.exceptionOrNull()?.let(::reasonOf)) }
        }
    }

    fun performContainerAction(containerId: String, action: DockerContainerAction) {
        val hostId = _uiState.value.selectedHostId ?: return
        runAction(RowKey(hostId, RowKey.Kind.CONTAINER, containerId), action.verb()) {
            workspaceRepo.performContainerAction(hostId, containerId, action)
        }
    }

    fun performStackAction(stackName: String, action: DockerStackAction) {
        val hostId = _uiState.value.selectedHostId ?: return
        runAction(RowKey(hostId, RowKey.Kind.STACK, stackName), action.verb()) {
            workspaceRepo.performStackAction(hostId, stackName, action)
        }
    }

    private fun runAction(key: RowKey, verb: RowVerb, call: suspend () -> Result<DockerActionResult>) {
        if (_uiState.value.actions[key]?.phase == ActionPhase.BUSY) return
        _uiState.update { it.copy(actions = it.actions + (key to RowAction(verb, ActionPhase.BUSY))) }
        viewModelScope.launch {
            val error = call().exceptionOrNull()
            val end = if (error == null) {
                RowAction(verb, ActionPhase.DONE)
            } else {
                RowAction(verb, ActionPhase.FAILED, reasonOf(error))
            }
            // Signing out clears the actions; a reply that comes later must not bring one back.
            _uiState.update { if (key in it.actions) it.copy(actions = it.actions + (key to end)) else it }
            if (error != null) return@launch
            delay(DONE_NOTE_MS)
            _uiState.update { if (it.actions[key] === end) it.copy(actions = it.actions - key) else it }
        }
    }

    fun viewContainerLogs(container: DockerContainer) {
        val hostId = _uiState.value.selectedHostId ?: return
        openLogs(WorkspacePage.Logs(hostId, container))
    }

    private fun openLogs(page: WorkspacePage.Logs) {
        _uiState.update { it.copy(page = page) }
        viewModelScope.launch {
            val result = workspaceRepo.fetchContainerLogs(page.hostId, page.container.id, tail = LOG_LINES)
            _uiState.update {
                if (it.page !== page) return@update it
                it.copy(page = page.copy(text = result.getOrNull()?.logs, error = result.exceptionOrNull()?.let(::reasonOf)))
            }
        }
    }

    fun browseDirectory(path: String) {
        val hostId = _uiState.value.selectedHostId ?: return
        viewModelScope.launch {
            val result = workspaceRepo.browseSftpDirectory(hostId, path)
            updateIfSelected(hostId) { it.copy(filesError = result.exceptionOrNull()?.let(::reasonOf)) }
        }
    }

    fun openFile(entry: SftpEntry) = openEditor(WorkspacePage.Target.File(entry))

    fun openCompose(stackName: String) = openEditor(WorkspacePage.Target.Compose(stackName))

    private fun openEditor(target: WorkspacePage.Target) {
        val hostId = _uiState.value.selectedHostId ?: return
        loadEditor(WorkspacePage.Editor(hostId, target))
    }

    private fun loadEditor(page: WorkspacePage.Editor) {
        _uiState.update { it.copy(page = page) }
        viewModelScope.launch {
            val opened = when (val target = page.target) {
                is WorkspacePage.Target.File -> workspaceRepo.readSftpFile(page.hostId, target.entry.path).map { file ->
                    page.copy(savedText = file.content, draft = file.content, readOnly = file.isTruncated)
                }
                is WorkspacePage.Target.Compose -> workspaceRepo.getStackCompose(page.hostId, target.stackName).map { file ->
                    page.copy(savedText = file.content, draft = file.content)
                }
            }.getOrElse { page.copy(status = EditorStatus.Failed(reasonOf(it))) }
            // Closed or replaced while it was loading: do not bring it back.
            _uiState.update { if (it.page === page) it.copy(page = opened) else it }
        }
    }

    /** Reads the open page again after it could not be read. */
    fun retryPage() {
        when (val page = _uiState.value.page) {
            is WorkspacePage.Logs -> openLogs(WorkspacePage.Logs(page.hostId, page.container))
            is WorkspacePage.Editor -> if (page.savedText == null) loadEditor(WorkspacePage.Editor(page.hostId, page.target))
            null -> Unit
        }
    }

    fun editDraft(text: String) = updateEditor {
        if (it.readOnly || it.draft == text) it else it.copy(draft = text, askDiscard = false, status = it.statusWhileTyping())
    }

    /** A save under way keeps its status; "Saved" and an old failure go away with the next change. */
    private fun WorkspacePage.Editor.statusWhileTyping(): EditorStatus = if (saving) status else EditorStatus.Idle

    /** Writes the draft back. [apply] also brings a compose stack up with the new file. */
    fun savePage(apply: Boolean = false) {
        val page = _uiState.value.page as? WorkspacePage.Editor ?: return
        if (page.saving || page.readOnly || page.savedText == null) return
        val text = page.draft
        updateEditor { it.copy(status = EditorStatus.Saving, askDiscard = false) }
        viewModelScope.launch {
            val saved = when (val target = page.target) {
                is WorkspacePage.Target.File -> workspaceRepo.writeSftpFile(page.hostId, target.entry.path, text)
                is WorkspacePage.Target.Compose -> workspaceRepo.updateStackCompose(page.hostId, target.stackName, text)
            }
            saved.exceptionOrNull()?.let { error ->
                updateSame(page) { it.copy(status = EditorStatus.Failed("Not saved. ${reasonOf(error)}")) }
                return@launch
            }
            val stackName = (page.target as? WorkspacePage.Target.Compose)?.stackName
            if (!apply || stackName == null) {
                updateSame(page) { it.copy(savedText = text, status = EditorStatus.Saved) }
                return@launch
            }
            updateSame(page) { it.copy(savedText = text, status = EditorStatus.Applying) }
            val error = workspaceRepo.performStackAction(page.hostId, stackName, DockerStackAction.UP).exceptionOrNull()
            val status = if (error == null) {
                EditorStatus.Applied
            } else {
                EditorStatus.Failed("Saved, but not applied. ${reasonOf(error)}")
            }
            updateSame(page) { it.copy(status = status) }
        }
    }

    /** Back on a page. Text that is not saved is asked about first, and a save under way is waited for. */
    fun closePage() {
        val editor = _uiState.value.page as? WorkspacePage.Editor
        when {
            editor?.saving == true -> Unit
            editor?.dirty == true && !editor.askDiscard -> updateEditor { it.copy(askDiscard = true) }
            // Back a second time means "no, stay": it must never be the way to lose the text.
            editor?.dirty == true -> keepEditing()
            else -> _uiState.update { it.copy(page = null) }
        }
    }

    fun keepEditing() = updateEditor { it.copy(askDiscard = false) }

    fun discardPage() {
        _uiState.update { it.copy(page = null) }
    }

    private fun updateEditor(transform: (WorkspacePage.Editor) -> WorkspacePage.Editor) {
        _uiState.update { state ->
            (state.page as? WorkspacePage.Editor)?.let { state.copy(page = transform(it)) } ?: state
        }
    }

    private fun updateSame(page: WorkspacePage.Editor, transform: (WorkspacePage.Editor) -> WorkspacePage.Editor) {
        updateEditor { if (page.sameTarget(it)) transform(it) else it }
    }

    companion object {
        fun provideFactory(
            workspaceRepo: WorkspaceTreeRepository,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return WorkspaceViewModel(workspaceRepo) as T
            }
        }
    }
}
