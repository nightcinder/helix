package com.onyxlens.helix.house

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the House window needs from a house, and all it knows about one: what is there, and "set this".
 */
interface HouseSource {
    /** The last thing the house itself said. Never a guess about what a command will do. */
    val state: StateFlow<HouseState>

    /**
     * Passes [value] on to the tile or room with this [id]. Returning means only that it was passed on: what came of
     * it is in [state]. Throws when it could not be passed on.
     */
    suspend fun set(id: String, value: HouseValue)

    /** Tries again after [HouseState.Unreachable]. */
    fun reconnect()
}

/** Self-contained driver HTML page and its initial Control4 variable snapshot. */
@Immutable
data class HousePageDocument(
    val id: String,
    val html: String,
    val variables: Map<String, String>,
)

/** Live update for one variable on an open driver page. */
@Immutable
data class HousePageVariable(
    val pageId: String,
    val name: String,
    val value: String,
)

/** Optional capability implemented by a [HouseSource] that serves driver web pages over the bridge. */
interface HousePageSource {
    suspend fun loadPage(id: String): HousePageDocument
    suspend fun sendPageCommand(id: String, command: String)
    val pageVariables: Flow<HousePageVariable>
}

sealed interface HouseState {
    data object Connecting : HouseState

    /** [lastUpdateMs] is when the house last said something, if that is known. [reason] is Helix's own words. */
    data class Unreachable(val lastUpdateMs: Long? = null, val reason: String? = null) : HouseState

    data class Live(val rooms: List<HouseRoom>) : HouseState
}

/** Something a tile or a room can be set to, or says that it is. */
sealed interface HouseValue {
    /** 0 to 100. */
    data class Level(val percent: Int) : HouseValue
    data class Number(val number: Int) : HouseValue
    data class Shut(val shut: Boolean) : HouseValue
    data class Choice(val optionId: String?) : HouseValue
    data object Automatic : HouseValue
    data object Held : HouseValue
}

/** Every [id], of rooms and tiles together, is there once in a house. */
@Immutable
data class HouseRoom(
    val id: String,
    val name: String,
    val tiles: List<HouseTile>,
    /** One line that is true now, such as "Someone is here". */
    val note: String? = null,
    /** Null: the house does not say who is in charge of this room, and then the window does not either. */
    val control: RoomControl? = null,
    /** The one place that is about the whole house. It sums up the lamps of all rooms. */
    val wholeHouse: Boolean = false,
)

sealed interface RoomControl {
    val value: HouseValue

    data object Automatic : RoomControl {
        override val value get() = HouseValue.Automatic
    }

    /** Set by hand. [until] is a time as the house words it; null when it does not say. */
    data class Held(val by: String, val until: String? = null) : RoomControl {
        override val value get() = HouseValue.Held
    }
}

enum class LevelKind(val lamp: Boolean) { WARM_LAMP(true), NEUTRAL_LAMP(true), CURTAIN(false) }

enum class DoorKind { DOOR, LOCK }

/** One thing in a room, by what can be done with it. */
@Immutable
sealed interface HouseTile {
    val id: String
    val name: String

    /** What it says that it is. Null for a tile that cannot be set. */
    val value: HouseValue?

    data class Level(
        override val id: String,
        override val name: String,
        val percent: Int,
        val kind: LevelKind = LevelKind.WARM_LAMP,
        /** False: a lamp that is only on or off. */
        val dimmable: Boolean = true,
        /** False: the house has it, but it does not answer. */
        val answers: Boolean = true,
        val note: String? = null,
    ) : HouseTile {
        override val value get() = HouseValue.Level(percent)
    }

    data class Stepper(
        override val id: String,
        override val name: String,
        val number: Int,
        val range: IntRange,
        val step: Int = 1,
        /** Follows the number: a degree sign, for example. */
        val unit: String = "",
        val note: String? = null,
    ) : HouseTile {
        override val value get() = HouseValue.Number(number)
    }

    data class Door(
        override val id: String,
        override val name: String,
        val kind: DoorKind,
        val shut: Boolean,
        val note: String? = null,
        /** The house says that this needs a look: open for too long, for example. */
        val warning: Boolean = false,
    ) : HouseTile {
        override val value get() = HouseValue.Shut(shut)
    }

    data class Scene(
        override val id: String,
        override val name: String,
        val options: List<SceneOption>,
        val activeId: String? = null,
    ) : HouseTile {
        override val value get() = HouseValue.Choice(activeId)
    }

    /** Opens a page inside the window. With [cameras] that page has one picture for each name. */
    data class Page(
        override val id: String,
        override val name: String,
        val note: String? = null,
        val cameras: List<String> = emptyList(),
        val hasWebPage: Boolean = false,
    ) : HouseTile {
        override val value: HouseValue? get() = null
    }

    /** Only something to read. [name] is the whole line. */
    data class Status(
        override val id: String,
        override val name: String,
        val warning: Boolean = false,
    ) : HouseTile {
        override val value: HouseValue? get() = null
    }
}

@Immutable
data class SceneOption(val id: String, val name: String)
