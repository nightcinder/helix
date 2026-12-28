package com.onyxlens.helix.house

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the House window shows and which room is open. [commands] and [lights] ask things of the house. */
class HouseViewModel(
    private val source: HouseSource,
    signedIn: Flow<Boolean>,
    private val roomStore: HouseRoomStore,
) : ViewModel() {

    private val pageSource: HousePageSource? get() = source as? HousePageSource
    val hasPageSource: Boolean get() = pageSource != null

    private val _uiState = MutableStateFlow(HouseUiState())
    val uiState: StateFlow<HouseUiState> = _uiState.asStateFlow()

    private val _pageCommandErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val pageCommandErrors: StateFlow<Map<String, String>> = _pageCommandErrors.asStateFlow()

    private val pageWork = SupervisorJob(viewModelScope.coroutineContext[Job])
    private val pageQueues = ConcurrentHashMap<String, PageCommandQueue>()

    val commands = HouseCommands(source, _uiState, viewModelScope)
    val lights = HouseLights(_uiState, commands)

    init {
        viewModelScope.launch {
            val stored = roomStore.read()
            _uiState.update { if (it.pickedRoomId == null) it.copy(pickedRoomId = stored) else it }
        }
        viewModelScope.launch {
            combine(signedIn, source.state) { isSignedIn, state -> state.takeIf { isSignedIn } }.collect { state ->
                when (state) {
                    is HouseState.Live -> {
                        lights.remember(state.rooms)
                        _uiState.update { it.withReport(state.rooms) }
                    }
                    is HouseState.Unreachable -> drop(HouseLink.UNREACHABLE, state.lastUpdateMs, state.reason)
                    HouseState.Connecting -> drop(HouseLink.CONNECTING)
                    null -> {
                        lights.forget()
                        drop(HouseLink.CONNECTING)
                        _uiState.update { it.copy(roomOpen = false) }
                    }
                }
            }
        }
    }

    /** Everything that was on screen or on its way ends here. Nothing of it is sent later. */
    private fun drop(link: HouseLink, lastUpdateMs: Long? = null, reason: String? = null) {
        commands.cancelAll()
        pageWork.cancelChildren()
        _pageCommandErrors.value = emptyMap()
        _uiState.update { it.withoutHouse(link, lastUpdateMs, reason) }
    }

    fun selectRoom(id: String) {
        _uiState.update { (if (it.room?.id == id) it else it.leftRoom()).copy(pickedRoomId = id) }
        viewModelScope.launch { roomStore.write(id) }
    }

    fun setRoomOpen(open: Boolean) =
        _uiState.update { (if (open) it else it.leftRoom()).copy(roomOpen = open) }

    /** The user leaves the room or the window. A command that was given goes on, and its tile tells later. */
    fun leaveRoom() = _uiState.update { it.leftRoom() }

    fun openPage(id: String) = _uiState.update { it.copy(pageId = id, askingId = null) }

    fun closePage() {
        _uiState.value.pageId?.let(::clearPageCommandError)
        _uiState.update { it.copy(pageId = null) }
    }

    fun reconnect() {
        if (_uiState.value.link == HouseLink.UNREACHABLE) source.reconnect()
    }

    suspend fun loadPage(id: String): HousePageDocument {
        val pages = pageSource ?: error("House pages are not supported by this source.")
        return pages.loadPage(id)
    }

    /** Sends a driver page command serialized per page under [pageWork] so Back keeps it running. */
    fun dispatchPageCommand(id: String, command: String) {
        val pages = pageSource ?: return
        if (_uiState.value.link != HouseLink.LIVE) return
        clearPageCommandError(id)
        val queue = pageQueues.computeIfAbsent(id) { PageCommandQueue() }
        val seenFailures = queue.failures.get()
        viewModelScope.launch(pageWork) {
            queue.lock.withLock {
                coroutineContext.ensureActive()
                if (_uiState.value.link != HouseLink.LIVE || queue.failures.get() != seenFailures) return@withLock
                val err = sendPageCommandOrError(pages, id, command)
                coroutineContext.ensureActive()
                if (err != null && _uiState.value.link == HouseLink.LIVE) {
                    queue.failures.incrementAndGet()
                    _pageCommandErrors.update { it + (id to err) }
                }
            }
        }
    }

    fun clearPageCommandError(id: String) {
        _pageCommandErrors.update { it - id }
    }

    fun pageVariables(id: String): Flow<HousePageVariable> =
        pageSource?.pageVariables?.filter { it.pageId == id } ?: emptyFlow()

    companion object {
        fun provideFactory(
            source: HouseSource,
            signedIn: Flow<Boolean>,
            roomStore: HouseRoomStore,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                HouseViewModel(source, signedIn, roomStore) as T
        }
    }
}

private class PageCommandQueue(
    val lock: Mutex = Mutex(),
    val failures: AtomicLong = AtomicLong(0L),
)

private suspend fun sendPageCommandOrError(
    pages: HousePageSource,
    id: String,
    command: String,
): String? = try {
    pages.sendPageCommand(id, command)
    null
} catch (e: CancellationException) {
    throw e
} catch (e: IOException) {
    e.message ?: "Command didn't reach the house."
}
