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
    val errorMessage: String? = null,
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
    data class EditFile(val entry: SftpEntry, val content: String) : WorkspaceDialog()
}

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
            workspaceRepo.stacksByHost.collect { stacksMap ->
                val currentHostId = _uiState.value.selectedHostId
                _uiState.update { current ->
                    current.copy(stacks = currentHostId?.let { stacksMap[it] } ?: emptyList())
                }
            }
        }
        viewModelScope.launch {
            workspaceRepo.containersByHost.collect { containersMap ->
                val currentHostId = _uiState.value.selectedHostId
                _uiState.update { current ->
                    current.copy(containers = currentHostId?.let { containersMap[it] } ?: emptyList())
                }
            }
        }
        viewModelScope.launch {
            workspaceRepo.sftpEntriesByHost.collect { entriesMap ->
                val currentHostId = _uiState.value.selectedHostId
                _uiState.update { current ->
                    current.copy(sftpEntries = currentHostId?.let { entriesMap[it] } ?: emptyList())
                }
            }
        }
        viewModelScope.launch {
            workspaceRepo.sftpCurrentPathByHost.collect { pathMap ->
                val currentHostId = _uiState.value.selectedHostId
                _uiState.update { current ->
                    current.copy(sftpCurrentPath = currentHostId?.let { pathMap[it] } ?: "/")
                }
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
            workspaceRepo.lastError.collect { error ->
                if (error != null) {
                    _uiState.update { it.copy(errorMessage = userFacingErrorMessage(error)) }
                }
            }
        }
    }

    fun selectHost(hostId: Long) {
        _uiState.update { it.copy(selectedHostId = hostId) }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            workspaceRepo.connectHostWorkspace(hostId)
            val refresh = workspaceRepo.refreshDockerTree(hostId)
            workspaceRepo.browseSftpDirectory(hostId, "/")
            // Set the failure explicitly: the shared lastError flow is reset by the SFTP call right after
            // and a conflated collector would never see it.
            _uiState.update { it.copy(isLoading = false, errorMessage = userFacingErrorMessage(refresh.exceptionOrNull()) ?: it.errorMessage) }
        }
    }

    fun performContainerAction(containerId: String, action: DockerContainerAction) {
        val hostId = _uiState.value.selectedHostId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = workspaceRepo.performContainerAction(hostId, containerId, action)
            _uiState.update { it.copy(isLoading = false) }
            result.onFailure { error ->
                _uiState.update { it.copy(errorMessage = userFacingErrorMessage(error)) }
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
                    _uiState.update {
                        it.copy(
                            selectedContainerLogs = logs,
                            activeDialog = WorkspaceDialog.ContainerLogs(container)
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update { it.copy(errorMessage = userFacingErrorMessage(error)) }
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
                _uiState.update { it.copy(errorMessage = userFacingErrorMessage(error)) }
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
                _uiState.update { it.copy(errorMessage = userFacingErrorMessage(error)) }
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
                    _uiState.update {
                        it.copy(
                            openFileContent = content,
                            activeDialog = WorkspaceDialog.EditFile(entry, content.content)
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update { it.copy(errorMessage = userFacingErrorMessage(error)) }
                }
            )
        }
    }

    fun saveFile(path: String, content: String) {
        val hostId = _uiState.value.selectedHostId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = workspaceRepo.writeSftpFile(hostId, path, content)
            _uiState.update { it.copy(isLoading = false) }
            result.fold(
                onSuccess = {
                    dismissDialog()
                },
                onFailure = { error ->
                    _uiState.update { it.copy(errorMessage = userFacingErrorMessage(error)) }
                }
            )
        }
    }

    fun dismissDialog() {
        _uiState.update { it.copy(activeDialog = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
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
