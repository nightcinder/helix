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
    val filesLoading: Boolean = false,
    /** Why [selectedHostId] has no containers to show; a failure of any other host is never put here. */
    val errorMessage: String? = null,
    /** Why the folder of [selectedHostId] could not be listed. */
    val filesError: String? = null,
    /** What the last action on each container or stack is doing, for every host, so leaving one loses nothing. */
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
        /** Why the text cannot be saved back without damage; null when it can. */
        val locked: Locked? = null,
        val status: EditorStatus = EditorStatus.Idle,
        val askDiscard: Boolean = false,
        /** The field that typed [draft]. The phone and the glasses can show the same editor. */
        val typedIn: Any? = null,
    ) : WorkspacePage {
        val readOnly: Boolean get() = locked != null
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

    enum class Locked {
        /** Only the start of the file was sent. */
        CUT_SHORT,

        /** The file has bytes that are not text. */
        NOT_TEXT,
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

/** Applies a reply for [hostId] only while that host is still the selected one. */
private fun MutableStateFlow<WorkspaceUiState>.updateIfSelected(
    hostId: Long,
    transform: (WorkspaceUiState) -> WorkspaceUiState,
) = update { if (it.selectedHostId == hostId) transform(it) else it }

internal fun reasonOf(error: Throwable): String = userFacingErrorMessage(error) ?: "No reason given"

/** How long "running again" stays on a row before it goes back to its name. */
internal const val DONE_NOTE_MS = 2_600L

@Stable
class WorkspaceViewModel(
    private val workspaceRepo: WorkspaceTreeRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(WorkspaceUiState())
    val uiState: StateFlow<WorkspaceUiState> = _uiState.asStateFlow()

    /** The page over the lists: logs, a file or a compose file. */
    val pages = WorkspacePageControls(workspaceRepo, _uiState, viewModelScope)

    init {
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

    fun selectHost(hostId: Long) {
        _uiState.update {
            // A page that is still loading, or that only shows logs, belongs to the host that is being left.
            // An editor stays: it may hold text that is not saved yet.
            val holdsText = (it.page as? WorkspacePage.Editor)?.savedText != null
            it.withListsOf(hostId, workspaceRepo).copy(
                errorMessage = null,
                filesError = null,
                page = it.page?.takeIf { page -> page.hostId == hostId || holdsText },
            )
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
        _uiState.updateIfSelected(hostId) { it.copy(isLoading = true, filesLoading = true) }
        viewModelScope.launch {
            // Each failure comes from its own reply: the repository's lastError does not say which host it is for.
            workspaceRepo.connectHostWorkspace(hostId)
            val dockerError = workspaceRepo.refreshDockerTree(hostId).exceptionOrNull()?.let(::reasonOf)
            _uiState.updateIfSelected(hostId) { it.copy(errorMessage = dockerError, isLoading = false) }
            listFiles(hostId, path)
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
        pages.showLogs(WorkspacePage.Logs(hostId, container))
    }

    fun browseDirectory(path: String) {
        val hostId = _uiState.value.selectedHostId ?: return
        _uiState.updateIfSelected(hostId) { it.copy(filesLoading = true) }
        viewModelScope.launch { listFiles(hostId, path) }
    }

    private suspend fun listFiles(hostId: Long, path: String) {
        val error = workspaceRepo.browseSftpDirectory(hostId, path).exceptionOrNull()?.let(::reasonOf)
        _uiState.updateIfSelected(hostId) { it.copy(filesError = error, filesLoading = false) }
    }

    fun openFile(entry: SftpEntry) {
        val hostId = _uiState.value.selectedHostId ?: return
        pages.openEditor(WorkspacePage.Editor(hostId, WorkspacePage.Target.File(entry)))
    }

    fun openCompose(stackName: String) {
        val hostId = _uiState.value.selectedHostId ?: return
        pages.openEditor(WorkspacePage.Editor(hostId, WorkspacePage.Target.Compose(stackName)))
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
