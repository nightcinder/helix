package com.onyxlens.helix.house

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the House window shows and which room is open. [commands] and [lights] ask things of the house. */
class HouseViewModel(
    private val source: HouseSource,
    signedIn: Flow<Boolean>,
    private val roomStore: HouseRoomStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HouseUiState())
    val uiState: StateFlow<HouseUiState> = _uiState.asStateFlow()

    val commands = HouseCommands(source, _uiState, viewModelScope)
    val lights = HouseLights(uiState, commands)

    init {
        viewModelScope.launch {
            val stored = roomStore.read()
            _uiState.update { if (it.pickedRoomId == null) it.copy(pickedRoomId = stored) else it }
        }
        viewModelScope.launch {
            combine(signedIn, source.state) { isSignedIn, state -> state.takeIf { isSignedIn } }.collect(::onState)
        }
    }

    /** Null: signed out. */
    private fun onState(state: HouseState?) {
        when (state) {
            is HouseState.Live -> {
                lights.remember(state.rooms)
                _uiState.update { it.withReport(state.rooms) }
            }
            is HouseState.Unreachable -> drop(HouseLink.UNREACHABLE, state.lastUpdateMs)
            HouseState.Connecting -> drop(HouseLink.CONNECTING)
            null -> {
                lights.forget()
                drop(HouseLink.CONNECTING)
                _uiState.update { it.copy(roomOpen = false) }
            }
        }
    }

    /** Everything that was on screen or on its way ends here. Nothing of it is sent later. */
    private fun drop(link: HouseLink, lastUpdateMs: Long? = null) {
        commands.cancelAll()
        _uiState.update { it.leftRoom().copy(link = link, lastUpdateMs = lastUpdateMs, rooms = emptyList()) }
    }

    fun selectRoom(id: String) {
        _uiState.update { (if (it.room?.id == id) it else it.leftRoom()).copy(pickedRoomId = id) }
        viewModelScope.launch { roomStore.write(id) }
    }

    fun setRoomOpen(open: Boolean) =
        _uiState.update { (if (open) it else it.leftRoom()).copy(roomOpen = open) }

    /** The user leaves the room or the window. A command that was given still goes out. */
    fun leaveRoom() = _uiState.update { it.leftRoom() }

    fun openPage(id: String) = _uiState.update { it.copy(pageId = id, askingId = null) }

    fun closePage() = _uiState.update { it.copy(pageId = null) }

    fun reconnect() {
        if (_uiState.value.link == HouseLink.UNREACHABLE) source.reconnect()
    }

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
