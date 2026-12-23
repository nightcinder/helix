package com.onyxlens.helix.ui.state

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.onyxlens.helix.core.api.WorkspaceTreeRepository
import com.onyxlens.helix.core.model.DockerActionResult
import com.onyxlens.helix.core.model.DockerComposeFile
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerLogsResult
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.SftpFileContent
import com.onyxlens.helix.core.model.TermixHost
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
    val selectedContainerLogs: DockerLogsResult? = null,
    val selectedComposeFile: DockerComposeFile? = null,
    val sftpCurrentPath: String = "/",
    val sftpEntries: List<SftpEntry> = emptyList(),
    val openFileContent: SftpFileContent? = null,
    val isLoading: Boolean = false,
    /** A failure of [selectedHostId]; a failure of any other host is never put here. */
    val errorMessage: String? = null,
    /** A failed save. It is kept apart from [errorMessage] because the file may belong to a host left since. */
    val saveError: String? = null,
    val activeDialog: WorkspaceDialog? = null,
)

/** Empty-state text for the Docker list; a load failure must not read as "no containers". */
fun dockerEmptyStateMessage(errorMessage: String?): String =
    if (errorMessage.isNullOrBlank()) {
        "No Docker stacks or containers found for this host."
    } else {
        "Could not load Docker containers: $errorMessage"
    }

@Immutable
sealed class WorkspaceDialog {
    data class ContainerLogs(val container: DockerContainer) : WorkspaceDialog()
    data class EditCompose(val stackName: String, val content: String) : WorkspaceDialog()

    /** [hostId] is the host the file was read from; Save writes back there whatever is selected by then. */
    data class EditFile(val hostId: Long, val entry: SftpEntry, val content: String) : WorkspaceDialog()
}

/** Selects [hostId] together with its own lists, so the state never pairs one host with another host's data. */
private fun WorkspaceUiState.withListsOf(hostId: Long?, repo: WorkspaceTreeRepository): WorkspaceUiState = copy(
    selectedHostId = hostId,
    stacks = repo.stacksByHost.value[hostId].orEmpty(),
    containers = repo.containersByHost.value[hostId].orEmpty(),
    sftpEntries = repo.sftpEntriesByHost.value[hostId].orEmpty(),
    sftpCurrentPath = repo.sftpCurrentPathByHost.value[hostId] ?: "/",
)

/** Shows [error] only while [hostId], the host it came from, is still the selected one. */
private fun WorkspaceUiState.withErrorFrom(hostId: Long, error: Throwable): WorkspaceUiState =
    if (selectedHostId == hostId) copy(errorMessage = userFacingErrorMessage(error)) else this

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
            workspaceRepo.openFileContent.collect { fileContent ->
                _uiState.update { it.copy(openFileContent = fileContent) }
            }
        }
        viewModelScope.launch {
            workspaceRepo.isLoading.collect { loading ->
                _uiState.update { it.copy(isLoading = loading) }
            }
        }
        viewModelScope.launch {
            // An open dialog holds its own copy of a file or log.
            workspaceRepo.workspaceClears.drop(1).collect { _uiState.value = WorkspaceUiState() }
        }
    }

    /** Applies a reply for [hostId] only while that host is still the selected one. */
    private fun updateIfSelected(hostId: Long, transform: (WorkspaceUiState) -> WorkspaceUiState) {
        _uiState.update { if (it.selectedHostId == hostId) transform(it) else it }
    }

    fun selectHost(hostId: Long) {
        _uiState.update { it.withListsOf(hostId, workspaceRepo).copy(isLoading = true, errorMessage = null) }
        viewModelScope.launch {
            // Each failure comes from its own reply: the repository's lastError does not say which host it is for.
            workspaceRepo.connectHostWorkspace(hostId).onFailure { error ->
                _uiState.update { it.withErrorFrom(hostId, error) }
            }
            val refresh = workspaceRepo.refreshDockerTree(hostId).onFailure { error ->
                _uiState.update { it.withErrorFrom(hostId, error) }
            }
            val browse = workspaceRepo.browseSftpDirectory(hostId, "/")
            // A Docker failure explains the empty container list, so a file failure does not replace it.
            if (refresh.isSuccess) browse.onFailure { error -> _uiState.update { it.withErrorFrom(hostId, error) } }
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    fun performContainerAction(containerId: String, action: DockerContainerAction) {
        val hostId = _uiState.value.selectedHostId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = workspaceRepo.performContainerAction(hostId, containerId, action)
            _uiState.update { it.copy(isLoading = false) }
            result.onFailure { error ->
                _uiState.update { it.withErrorFrom(hostId, error) }
            }
        }
    }

    fun viewContainerLogs(container: DockerContainer) {
        val hostId = _uiState.value.selectedHostId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = workspaceRepo.fetchContainerLogs(hostId, container.id, tail = 200)
            _uiState.update { it.copy(isLoading = false) }
            result.fold(
                onSuccess = { logs ->
                    updateIfSelected(hostId) {
                        it.copy(
                            selectedContainerLogs = logs,
                            activeDialog = WorkspaceDialog.ContainerLogs(container)
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update { it.withErrorFrom(hostId, error) }
                }
            )
        }
    }

    fun performStackAction(stackName: String, action: DockerStackAction) {
        val hostId = _uiState.value.selectedHostId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = workspaceRepo.performStackAction(hostId, stackName, action)
            _uiState.update { it.copy(isLoading = false) }
            result.onFailure { error ->
                _uiState.update { it.withErrorFrom(hostId, error) }
            }
        }
    }

    fun browseDirectory(path: String) {
        val hostId = _uiState.value.selectedHostId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = workspaceRepo.browseSftpDirectory(hostId, path)
            _uiState.update { it.copy(isLoading = false) }
            result.onFailure { error ->
                _uiState.update { it.withErrorFrom(hostId, error) }
            }
        }
    }

    fun openFile(entry: SftpEntry) {
        val hostId = _uiState.value.selectedHostId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = workspaceRepo.readSftpFile(hostId, entry.path)
            _uiState.update { it.copy(isLoading = false) }
            result.fold(
                onSuccess = { content ->
                    updateIfSelected(hostId) {
                        it.copy(
                            openFileContent = content,
                            activeDialog = WorkspaceDialog.EditFile(hostId, entry, content.content)
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update { it.withErrorFrom(hostId, error) }
                }
            )
        }
    }

    fun saveFile(file: WorkspaceDialog.EditFile, content: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, saveError = null) }
            val result = workspaceRepo.writeSftpFile(file.hostId, file.entry.path, content)
            _uiState.update { it.copy(isLoading = false) }
            result.fold(
                onSuccess = {
                    dismissDialog()
                },
                onFailure = { error ->
                    val reason = userFacingErrorMessage(error)
                    _uiState.update {
                        it.copy(saveError = "Could not save ${file.entry.path} to the host it was opened from: $reason")
                    }
                }
            )
        }
    }

    fun dismissDialog() {
        _uiState.update { it.copy(activeDialog = null) }
    }

    fun dismissSaveError() {
        _uiState.update { it.copy(saveError = null) }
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
