package com.onyxlens.helix.api

import com.onyxlens.helix.core.api.DockerApi
import com.onyxlens.helix.core.api.SftpApi
import com.onyxlens.helix.core.api.WorkspaceTreeRepository
import com.onyxlens.helix.core.model.DockerActionResult
import com.onyxlens.helix.core.model.DockerComposeFile
import com.onyxlens.helix.core.model.DockerContainer
import com.onyxlens.helix.core.model.DockerContainerAction
import com.onyxlens.helix.core.model.DockerLogsResult
import com.onyxlens.helix.core.model.DockerSshSession
import com.onyxlens.helix.core.model.DockerStack
import com.onyxlens.helix.core.model.DockerStackAction
import com.onyxlens.helix.core.model.SftpEntry
import com.onyxlens.helix.core.model.SftpFileContent
import com.onyxlens.helix.core.model.SftpSession
import com.onyxlens.helix.core.model.SftpTransferResult
import com.onyxlens.helix.core.model.TerminalTabState
import com.onyxlens.helix.core.model.TermixApiException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException

/**
 * Production implementation of [WorkspaceTreeRepository] backed by [DockerApi] and [SftpApi].
 *
 * Manages per-host Docker SSH sessions, hierarchical stacks & containers, container logs,
 * SFTP directory browsing & file editing, and active terminal tab state.
 */
class WorkspaceTreeRepositoryImpl(
    private val dockerApi: DockerApi,
    private val sftpApi: SftpApi,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : WorkspaceTreeRepository {

    private val _dockerSessionsByHost = MutableStateFlow<Map<Long, DockerSshSession>>(emptyMap())
    override val dockerSessionsByHost: StateFlow<Map<Long, DockerSshSession>> =
        _dockerSessionsByHost.asStateFlow()

    private val _stacksByHost = MutableStateFlow<Map<Long, List<DockerStack>>>(emptyMap())
    override val stacksByHost: StateFlow<Map<Long, List<DockerStack>>> =
        _stacksByHost.asStateFlow()

    private val _containersByHost = MutableStateFlow<Map<Long, List<DockerContainer>>>(emptyMap())
    override val containersByHost: StateFlow<Map<Long, List<DockerContainer>>> =
        _containersByHost.asStateFlow()

    private val _containerLogs = MutableStateFlow<Map<String, DockerLogsResult>>(emptyMap())
    override val containerLogs: StateFlow<Map<String, DockerLogsResult>> =
        _containerLogs.asStateFlow()

    private val _sftpSessionsByHost = MutableStateFlow<Map<Long, SftpSession>>(emptyMap())
    override val sftpSessionsByHost: StateFlow<Map<Long, SftpSession>> =
        _sftpSessionsByHost.asStateFlow()

    private val _sftpCurrentPathByHost = MutableStateFlow<Map<Long, String>>(emptyMap())
    override val sftpCurrentPathByHost: StateFlow<Map<Long, String>> =
        _sftpCurrentPathByHost.asStateFlow()

    private val _sftpEntriesByHost = MutableStateFlow<Map<Long, List<SftpEntry>>>(emptyMap())
    override val sftpEntriesByHost: StateFlow<Map<Long, List<SftpEntry>>> =
        _sftpEntriesByHost.asStateFlow()

    private val _openFileContent = MutableStateFlow<SftpFileContent?>(null)
    override val openFileContent: StateFlow<SftpFileContent?> = _openFileContent.asStateFlow()

    private val _terminalTabs = MutableStateFlow<List<TerminalTabState>>(emptyList())
    override val terminalTabs: StateFlow<List<TerminalTabState>> = _terminalTabs.asStateFlow()

    private val _activeTerminalTabId = MutableStateFlow<String?>(null)
    override val activeTerminalTabId: StateFlow<String?> = _activeTerminalTabId.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    override val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _lastError = MutableStateFlow<TermixApiException?>(null)
    override val lastError: StateFlow<TermixApiException?> = _lastError.asStateFlow()

    private val _workspaceClears = MutableStateFlow(0)
    override val workspaceClears: StateFlow<Int> = _workspaceClears.asStateFlow()

    /** Per host. Signing out empties both, so that a new session never waits for a connect of the old one. */
    private val dockerConnects = ConcurrentHashMap<Long, SharedConnect>()
    private val sftpConnects = ConcurrentHashMap<Long, SharedConnect>()

    /** Keeps [clearWorkspace] from running between the check and the write in [publish]. */
    private val clearLock = Any()

    private val treeReads = AtomicLong()

    /** For each host the read that its containers are from. Only touched inside [publish]. */
    private val treeShown = mutableMapOf<Long, Long>()

    /**
     * Writes a reply only if the workspace was not cleared since its request started. A reply from before a clear
     * cancels its caller, so that no view model keeps a copy of it either.
     */
    private inline fun <T> publish(startedAt: Int, write: () -> T): T = synchronized(clearLock) {
        if (_workspaceClears.value != startedAt) throw CancellationException("Workspace cleared")
        write()
    }

    private fun <T> failure(startedAt: Int, t: Throwable): Result<T> = publish(startedAt) {
        if (t is CancellationException) throw t
        val apiEx = toTermixApiException(t)
        _lastError.value = apiEx
        Result.failure(apiEx)
    }

    override suspend fun openHost(hostId: Long): Result<Unit> = withContext(ioDispatcher) {
        val startedAt = _workspaceClears.value
        val refused = connectHostWorkspace(hostId).exceptionOrNull()
        val held = publish(startedAt) { dockerSession(hostId) }
        when {
            refused == null -> refreshDockerTree(hostId, mayLogIn = false)
            held == null -> Result.failure(refused)
            // Why there is no new session says more than what went wrong in the old one.
            else -> refreshDockerTree(hostId, mayLogIn = false)
                .fold(onSuccess = { Result.success(it) }, onFailure = { failure(startedAt, refused) })
        }
    }

    internal suspend fun connectHostWorkspace(hostId: Long): Result<DockerSshSession> =
        withContext(ioDispatcher) {
            val startedAt = _workspaceClears.value
            try {
                // Always a new session, unless another call made one while this one waited.
                val old = dockerSession(hostId)
                val session = connectDocker(hostId, startedAt) { dockerSession(hostId)?.takeIf { it != old } }
                publish(startedAt) { _lastError.value = null }
                Result.success(session)
            } catch (t: Throwable) {
                failure(startedAt, t)
            }
        }

    suspend fun keepaliveDockerSession(hostId: Long): Result<Boolean> =
        withContext(ioDispatcher) {
            val startedAt = _workspaceClears.value
            try {
                val alive = withDockerSession(hostId) { session -> dockerApi.keepaliveSsh(session.sessionId) }
                Result.success(alive)
            } catch (t: Throwable) {
                failure(startedAt, t)
            }
        }

    /** Without [mayLogIn] it reads only in the session that is there. */
    internal suspend fun refreshDockerTree(hostId: Long, mayLogIn: Boolean = true): Result<Unit> =
        withContext(ioDispatcher) {
            val startedAt = _workspaceClears.value
            val read = treeReads.incrementAndGet()
            _isLoading.value = true
            try {
                withDockerSession(hostId, mayLogIn) { session -> coroutineScope {
                    val containersDeferred = async { dockerApi.listContainers(session.sessionId, all = true) }
                    val stacksDeferred = async { runCatching { dockerApi.listStacks(session.sessionId) } }

                    val rawContainers = containersDeferred.await().map { container ->
                        container.copy(hostId = container.hostId ?: hostId)
                    }
                    val rawStacks = stacksDeferred.await().getOrElse { emptyList() }

                    val membership = stackMembers(rawStacks, rawContainers) { stack ->
                        serviceContainers(session.sessionId, stack)
                    }
                    val labelledContainers = rawContainers.map { c ->
                        if (c.stackName.isNullOrBlank()) c.copy(stackName = membership[c.bareName()]) else c
                    }

                    val enrichedStacks = mergeStacksAndContainers(hostId, rawStacks, labelledContainers)
                    // Keep the flat list consistent with the stacks (no stack member shows as standalone).
                    val stackOf = enrichedStacks.flatMap { s -> s.containers.map { it.id to s.name } }.toMap()
                    val finalContainers = labelledContainers.map { c ->
                        if (c.stackName.isNullOrBlank()) stackOf[c.id]?.let { c.copy(stackName = it) } ?: c else c
                    }

                    publish(startedAt) {
                        // A slow read from before an action must not take the place of the one after it.
                        if (read > (treeShown[hostId] ?: 0L)) {
                            treeShown[hostId] = read
                            _containersByHost.update { it + (hostId to finalContainers) }
                            _stacksByHost.update { it + (hostId to enrichedStacks) }
                        }
                        _lastError.value = null
                    }
                    Result.success(Unit)
                } }
            } catch (t: Throwable) {
                failure(startedAt, t)
            } finally {
                _isLoading.value = false
            }
        }

    override suspend fun performContainerAction(
        hostId: Long,
        containerId: String,
        action: DockerContainerAction,
    ): Result<DockerActionResult> =
        dockerAction(hostId) { session -> dockerApi.containerAction(session.sessionId, containerId, action) }

    /**
     * Reads the host again after the action, so a caller must not. Also after one that went wrong: the containers it
     * was for may be gone. When only the read fails, [lastError] says so.
     */
    private suspend fun dockerAction(
        hostId: Long,
        call: suspend (DockerSshSession) -> DockerActionResult,
    ): Result<DockerActionResult> = withContext(ioDispatcher) {
        val startedAt = _workspaceClears.value
        try {
            val reply = runCatching { withDockerSession(hostId, block = call).orThrow() }
            val error = reply.exceptionOrNull()
            if (error !is CancellationException) {
                val held = publish(startedAt) { dockerSession(hostId) }
                // The action had its login.
                if (held != null) refreshDockerTree(hostId, mayLogIn = false)
            }
            Result.success(reply.getOrThrow())
        } catch (t: Throwable) {
            failure(startedAt, t)
        }
    }

    override suspend fun fetchContainerLogs(
        hostId: Long,
        containerId: String,
        tail: Int,
    ): Result<DockerLogsResult> = withContext(ioDispatcher) {
        val startedAt = _workspaceClears.value
        try {
            val logs = withDockerSession(hostId) { session -> dockerApi.getContainerLogs(session.sessionId, containerId, tail) }
            publish(startedAt) {
                _containerLogs.update { it + (containerId to logs) }
                _lastError.value = null
            }
            Result.success(logs)
        } catch (t: Throwable) {
            failure(startedAt, t)
        }
    }

    override suspend fun performStackAction(
        hostId: Long,
        stackName: String,
        action: DockerStackAction,
    ): Result<DockerActionResult> =
        dockerAction(hostId) { session -> dockerApi.stackAction(session.sessionId, stackName, action) }

    override suspend fun getStackCompose(
        hostId: Long,
        stackName: String,
    ): Result<DockerComposeFile> = withContext(ioDispatcher) {
        val startedAt = _workspaceClears.value
        try {
            val compose = withDockerSession(hostId) { session -> dockerApi.getStackCompose(session.sessionId, stackName) }
            publish(startedAt) { _lastError.value = null }
            Result.success(compose)
        } catch (t: Throwable) {
            failure(startedAt, t)
        }
    }

    override suspend fun updateStackCompose(
        hostId: Long,
        stackName: String,
        content: String,
    ): Result<DockerComposeFile> = withContext(ioDispatcher) {
        val startedAt = _workspaceClears.value
        try {
            val updated = withDockerSession(hostId) { session -> dockerApi.updateStackCompose(session.sessionId, stackName, content) }
            publish(startedAt) { _lastError.value = null }
            Result.success(updated)
        } catch (t: Throwable) {
            failure(startedAt, t)
        }
    }

    override suspend fun browseSftpDirectory(
        hostId: Long,
        path: String,
    ): Result<List<SftpEntry>> = withContext(ioDispatcher) {
        val startedAt = _workspaceClears.value
        _isLoading.value = true
        try {
            val (targetPath, entries) = withSftpSession(hostId) { session ->
                val target = path.ifBlank { session.homePath.ifBlank { "/" } }
                target to resolveSymlinkDirectories(
                    sessionId = session.sessionId,
                    parentPath = target,
                    entries = sftpApi.listFiles(session.sessionId, target),
                )
            }
            publish(startedAt) {
                _sftpCurrentPathByHost.update { it + (hostId to targetPath) }
                _sftpEntriesByHost.update { it + (hostId to entries) }
                _lastError.value = null
            }
            Result.success(entries)
        } catch (t: Throwable) {
            failure(startedAt, t)
        } finally {
            _isLoading.value = false
        }
    }

    /**
     * Termix reports symlinks without their target type. Probe each symlink's resolved target with
     * a listing: when it succeeds the link points at a directory, so mark it as one (navigable).
     * Probe failures (file, dangling link) leave the entry as-is.
     */
    private suspend fun resolveSymlinkDirectories(
        sessionId: String,
        parentPath: String,
        entries: List<SftpEntry>,
    ): List<SftpEntry> = entries.map { entry ->
        if (!entry.isSymlink || entry.isDirectory) {
            entry
        } else {
            val isDirectoryTarget = try {
                sftpApi.listFiles(sessionId, entry.resolvedLinkPath(parentPath))
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                false
            }
            if (isDirectoryTarget) entry.copy(isDirectory = true) else entry
        }
    }

    override suspend fun readSftpFile(
        hostId: Long,
        path: String,
    ): Result<SftpFileContent> = withContext(ioDispatcher) {
        val startedAt = _workspaceClears.value
        try {
            val fileContent = withSftpSession(hostId) { session -> sftpApi.readFile(session.sessionId, path) }
            publish(startedAt) {
                _openFileContent.value = fileContent
                _lastError.value = null
            }
            Result.success(fileContent)
        } catch (t: Throwable) {
            failure(startedAt, t)
        }
    }

    override suspend fun writeSftpFile(
        hostId: Long,
        path: String,
        content: String,
    ): Result<SftpTransferResult> = withContext(ioDispatcher) {
        val startedAt = _workspaceClears.value
        try {
            val transfer = withSftpSession(hostId) { session -> sftpApi.writeFile(session.sessionId, path, content) }
            publish(startedAt) {
                _openFileContent.value = SftpFileContent(
                    path = path,
                    content = content,
                    sizeBytes = content.encodeToByteArray().size.toLong(),
                )
                _lastError.value = null
            }
            Result.success(transfer)
        } catch (t: Throwable) {
            failure(startedAt, t)
        }
    }

    override suspend fun transferSftpFileToHost(
        sourceHostId: Long,
        sourcePath: String,
        targetHostId: Long,
        targetPath: String,
    ): Result<SftpTransferResult> = withContext(ioDispatcher) {
        val startedAt = _workspaceClears.value
        try {
            var source = ensureSftpSession(sourceHostId, startedAt)
            var destination = if (targetHostId == sourceHostId) {
                source
            } else {
                ensureSftpSession(targetHostId, startedAt)
            }
            val result = try {
                sftpApi.transferToHost(
                    sourceSessionId = source.sessionId,
                    sourcePath = sourcePath,
                    destSessionId = destination.sessionId,
                    targetPath = targetPath,
                )
            } catch (t: TermixApiException) {
                if (!t.isStaleSessionError()) throw t
                val sourceStale = dropIfStale(sourceHostId, source, startedAt)
                val destinationStale = if (targetHostId == sourceHostId) {
                    sourceStale
                } else {
                    dropIfStale(targetHostId, destination, startedAt)
                }
                if (!sourceStale && !destinationStale) {
                    dropSftpSession(sourceHostId, source, startedAt)
                    if (targetHostId != sourceHostId) {
                        dropSftpSession(targetHostId, destination, startedAt)
                    }
                }
                source = ensureSftpSession(sourceHostId, startedAt)
                destination = if (targetHostId == sourceHostId) {
                    source
                } else {
                    ensureSftpSession(targetHostId, startedAt)
                }
                sftpApi.transferToHost(
                    sourceSessionId = source.sessionId,
                    sourcePath = sourcePath,
                    destSessionId = destination.sessionId,
                    targetPath = targetPath,
                )
            }
            publish(startedAt) { _lastError.value = null }
            Result.success(result.copy(targetHostId = result.targetHostId ?: targetHostId))
        } catch (t: Throwable) {
            failure(startedAt, t)
        }
    }

    override fun upsertTerminalTab(tab: TerminalTabState) {
        var addedNew = false
        _terminalTabs.update { current ->
            val idx = current.indexOfFirst { it.id == tab.id }
            if (idx >= 0) {
                current.toMutableList().also { it[idx] = tab }
            } else {
                addedNew = true
                current + tab
            }
        }
        if (addedNew || _activeTerminalTabId.value == null) {
            _activeTerminalTabId.value = tab.id
        }
    }

    override fun selectTerminalTab(tabId: String) {
        if (_terminalTabs.value.any { it.id == tabId }) {
            _activeTerminalTabId.value = tabId
        }
    }

    override fun closeTerminalTab(tabId: String) {
        _terminalTabs.update { current ->
            current.filterNot { it.id == tabId }
        }
        if (_activeTerminalTabId.value == tabId) {
            _activeTerminalTabId.value = _terminalTabs.value.lastOrNull()?.id
        }
    }

    override fun clearWorkspace(): Unit = synchronized(clearLock) {
        dockerConnects.clear()
        sftpConnects.clear()
        _dockerSessionsByHost.value = emptyMap()
        _stacksByHost.value = emptyMap()
        _containersByHost.value = emptyMap()
        _containerLogs.value = emptyMap()
        _sftpSessionsByHost.value = emptyMap()
        _sftpCurrentPathByHost.value = emptyMap()
        _sftpEntriesByHost.value = emptyMap()
        _openFileContent.value = null
        _terminalTabs.value = emptyList()
        _activeTerminalTabId.value = null
        _isLoading.value = false
        _lastError.value = null
        _workspaceClears.update { it + 1 }
    }

    // --- Internal Session & Tree Helpers ---

    /**
     * Termix keeps SSH sessions in memory, so a restart ends every session id Helix holds. Forget the one that
     * was refused, reconnect and try once more; a second failure is returned as it is. Without [mayLogIn] it
     * tries again only in a session that another call made.
     */
    private suspend fun <T> withDockerSession(
        hostId: Long,
        mayLogIn: Boolean = true,
        block: suspend (DockerSshSession) -> T,
    ): T {
        val startedAt = _workspaceClears.value
        val session = if (mayLogIn) ensureDockerSession(hostId, startedAt) else heldDockerSession(hostId)
        return try {
            block(session)
        } catch (t: TermixApiException) {
            if (!t.isStaleSessionError()) throw t
            // Another call may have reconnected already. Keep its session.
            publish(startedAt) { _dockerSessionsByHost.update { if (it[hostId] == session) it - hostId else it } }
            block(if (mayLogIn) ensureDockerSession(hostId, startedAt) else dockerSession(hostId) ?: throw t)
        }
    }

    private suspend fun <T> withSftpSession(hostId: Long, block: suspend (SftpSession) -> T): T {
        val startedAt = _workspaceClears.value
        val session = ensureSftpSession(hostId, startedAt)
        return try {
            block(session)
        } catch (t: TermixApiException) {
            if (!t.isStaleSessionError()) throw t
            publish(startedAt) { _sftpSessionsByHost.update { if (it[hostId] == session) it - hostId else it } }
            block(ensureSftpSession(hostId, startedAt))
        }
    }

    private fun dockerSession(hostId: Long): DockerSshSession? =
        _dockerSessionsByHost.value[hostId]?.takeIf { it.connected && it.sessionId.isNotBlank() }

    private fun heldDockerSession(hostId: Long): DockerSshSession = dockerSession(hostId)
        ?: throw TermixApiException.HttpError(httpStatus = 400, message = "Not connected to this host")

    private fun sftpSession(hostId: Long): SftpSession? =
        _sftpSessionsByHost.value[hostId]?.takeIf { it.connected && it.sessionId.isNotBlank() }

    private suspend fun ensureDockerSession(hostId: Long, startedAt: Int): DockerSshSession =
        dockerSession(hostId) ?: connectDocker(hostId, startedAt) { dockerSession(hostId) }

    private suspend fun connectDocker(
        hostId: Long,
        startedAt: Int,
        ready: () -> DockerSshSession?,
    ): DockerSshSession = dockerConnects.getOrPut(hostId) { SharedConnect() }.session({
        // After a sign-out a call that waited may not connect, nor use the session of whoever signs in next.
        publish(startedAt, ready)
    }) {
        val created = dockerApi.connectSsh(hostId).let { if (it.hostId == 0L) it.copy(hostId = hostId) else it }
        publish(startedAt) { _dockerSessionsByHost.update { it + (hostId to created) } }
        created
    }

    /** Only asks the server which transfer session is gone, after a transfer already failed as stale. */
    private suspend fun dropIfStale(hostId: Long, session: SftpSession, startedAt: Int): Boolean {
        val stale = try {
            sftpApi.listFiles(session.sessionId, "/")
            false
        } catch (t: TermixApiException) {
            t.isStaleSessionError()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            false
        }
        if (stale) dropSftpSession(hostId, session, startedAt)
        return stale
    }

    private fun dropSftpSession(hostId: Long, session: SftpSession, startedAt: Int) {
        publish(startedAt) {
            _sftpSessionsByHost.update { if (it[hostId] == session) it - hostId else it }
        }
    }

    private suspend fun ensureSftpSession(hostId: Long, startedAt: Int): SftpSession =
        sftpSession(hostId) ?: sftpConnects.getOrPut(hostId) { SharedConnect() }.session({
            publish(startedAt) { sftpSession(hostId) }
        }) {
            val created = sftpApi.connect(hostId).let { if (it.hostId == 0L) it.copy(hostId = hostId) else it }
            publish(startedAt) { _sftpSessionsByHost.update { it + (hostId to created) } }
            created
        }

    /** Empty when Termix could not say; it also answers with an empty list when `docker compose ps` failed. */
    private suspend fun serviceContainers(sessionId: String, stackName: String): List<String> = try {
        dockerApi.listStackContainerNames(sessionId, stackName).map { it.removePrefix("/") }
    } catch (e: TermixApiException) {
        if (e.isStaleSessionError()) throw e
        emptyList()
    } catch (_: java.io.IOException) {
        // The connection dropped while the reply came in.
        emptyList()
    }

    private fun mergeStacksAndContainers(
        hostId: Long,
        rawStacks: List<DockerStack>,
        containers: List<DockerContainer>,
    ): List<DockerStack> {
        val groupedByStack = containers
            .filter { !it.stackName.isNullOrBlank() }
            .groupBy { it.stackName!!.trim() }

        val knownStackNames = mutableSetOf<String>()
        val result = mutableListOf<DockerStack>()

        for (stack in rawStacks) {
            knownStackNames.add(stack.name)
            val matchedContainers = if (stack.containers.isNotEmpty()) {
                stack.containers.map { it.copy(hostId = it.hostId ?: hostId) }
            } else {
                groupedByStack[stack.name].orEmpty()
            }
            val runningCount = if (matchedContainers.isNotEmpty()) {
                matchedContainers.count { it.isRunning }
            } else {
                stack.runningCount
            }
            val serviceCount = if (matchedContainers.isNotEmpty()) {
                matchedContainers.size
            } else {
                stack.serviceCount
            }
            val status = stack.status.ifBlank {
                when {
                    serviceCount == 0 -> "empty"
                    runningCount == serviceCount -> "running"
                    runningCount > 0 -> "partial"
                    else -> "stopped"
                }
            }
            result.add(
                stack.copy(
                    hostId = stack.hostId ?: hostId,
                    containers = matchedContainers,
                    serviceCount = serviceCount,
                    runningCount = runningCount,
                    status = status,
                )
            )
        }

        // Synthesize stacks discovered via container stackName label that were not in rawStacks
        for ((stackName, stackContainers) in groupedByStack) {
            if (stackName !in knownStackNames) {
                val running = stackContainers.count { it.isRunning }
                val total = stackContainers.size
                val status = when {
                    running == total -> "running"
                    running > 0 -> "partial"
                    else -> "stopped"
                }
                result.add(
                    DockerStack(
                        name = stackName,
                        status = status,
                        serviceCount = total,
                        runningCount = running,
                        containers = stackContainers,
                        hostId = hostId,
                    )
                )
            }
        }

        return result
    }

    private fun toTermixApiException(throwable: Throwable): TermixApiException {
        return when (throwable) {
            is TermixApiException ->
                if (throwable.isDockerDisabledError()) {
                    TermixApiException.HttpError(
                        httpStatus = 403,
                        errorCode = DOCKER_DISABLED_CODE,
                        responseBody = (throwable as? TermixApiException.HttpError)?.responseBody,
                        message = "Docker is not enabled for this host in Termix Host Settings",
                    )
                } else {
                    throwable
                }
            is java.io.IOException -> termixNetworkError(throwable)
            is kotlinx.serialization.SerializationException -> TermixApiException.ParseError(
                message = "Termix sent a reply Helix could not read",
                cause = throwable,
            )
            else -> TermixApiException.HttpError(
                httpStatus = -1,
                message = throwable.message ?: "Unexpected error",
            )
        }
    }
}

private const val DOCKER_DISABLED_CODE = "DOCKER_DISABLED"

private fun TermixApiException.isDockerDisabledError(): Boolean {
    val http = this as? TermixApiException.HttpError ?: return false
    return http.errorCode == DOCKER_DISABLED_CODE ||
        http.responseBody.orEmpty().contains(DOCKER_DISABLED_CODE) ||
        http.message.contains(DOCKER_DISABLED_CODE)
}

/** Docker Manager answers 200 with `success: false` when Docker itself refused. That is a failure, not a result. */
private fun DockerActionResult.orThrow(): DockerActionResult {
    if (success) return this
    val reason = listOf(message, output).firstOrNull { !it.isNullOrBlank() }?.trim() ?: "Docker refused it"
    throw TermixApiException.HttpError(httpStatus = 200, errorCode = "DOCKER_ACTION_FAILED", message = reason)
}
