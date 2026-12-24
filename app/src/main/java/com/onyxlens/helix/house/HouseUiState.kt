package com.onyxlens.helix.house

import androidx.compose.runtime.Immutable

enum class HouseLink { CONNECTING, LIVE, UNREACHABLE }

/** A command that the house has not answered yet. */
@Immutable
data class PendingChange(
    val target: HouseValue,
    /** What the tile says that it is, for the tick at the old level. */
    val reported: HouseValue,
    /** Tells this command from an earlier one on the same tile. */
    val attempt: Long,
    /** Targets of earlier commands. Their late reports are no answer to this one. */
    val superseded: Set<HouseValue> = emptySet(),
)

/** A command after which nothing changed. */
@Immutable
data class Unchanged(val target: HouseValue, val reported: HouseValue, val superseded: Set<HouseValue>)

@Immutable
data class HouseUiState(
    val link: HouseLink = HouseLink.CONNECTING,
    val lastUpdateMs: Long? = null,
    /** As the house last reported it. Empty unless [link] is live, so old values cannot be shown as if they were. */
    val rooms: List<HouseRoom> = emptyList(),
    val pickedRoomId: String? = null,
    /** On a narrow screen: the room is open, not the list. */
    val roomOpen: Boolean = false,
    val pageId: String? = null,
    /** The door that asks whether it should really open. */
    val askingId: String? = null,
    val pending: Map<String, PendingChange> = emptyMap(),
    val unchanged: Map<String, Unchanged> = emptyMap(),
) {
    val room: HouseRoom? get() = rooms.firstOrNull { it.id == pickedRoomId } ?: rooms.firstOrNull()

    val page: HouseTile.Page? get() = pageId?.let { rooms.tile(it) as? HouseTile.Page }

    /** What to draw: where the newest command goes, else what the house said. */
    fun shown(id: String): HouseValue? = pending[id]?.target ?: rooms.settable(id)

    fun shownPercent(tile: HouseTile.Level): Int = (shown(tile.id) as? HouseValue.Level)?.percent ?: tile.percent
}

internal fun List<HouseRoom>.tile(id: String): HouseTile? =
    firstNotNullOfOrNull { room -> room.tiles.firstOrNull { it.id == id } }

/** The value that the tile or room says it has; null when it is gone, does not answer or cannot be set. */
internal fun List<HouseRoom>.settable(id: String): HouseValue? {
    val tile = tile(id)
    return when {
        tile is HouseTile.Level && !tile.answers -> null
        tile != null -> tile.value
        else -> firstOrNull { it.id == id }?.control?.value
    }
}

/** What becomes of a pending command when the tile says [now]. Null: this is the answer. */
private fun PendingChange.after(now: HouseValue?): PendingChange? {
    if (now == null) return null
    return when (now) {
        // Not a word about this tile yet. This comes first: a command back to the old value starts at its target.
        reported -> this
        target -> null
        in superseded -> copy(reported = now)
        // Another value than was asked for. It is what the tile is, so it is what shows.
        else -> null
    }
}

/** The house reported [next]. Whatever that settles or makes untrue goes away. */
internal fun HouseUiState.withReport(next: List<HouseRoom>): HouseUiState = copy(
    link = HouseLink.LIVE,
    lastUpdateMs = null,
    rooms = next,
    pageId = pageId?.takeIf { next.tile(it) is HouseTile.Page },
    askingId = askingId?.takeIf { (next.tile(it) as? HouseTile.Door)?.shut == true },
    pending = pending.mapNotNull { (id, change) -> change.after(next.settable(id))?.let { id to it } }.toMap(),
    unchanged = unchanged.filter { (id, note) -> next.settable(id) == note.reported },
)

/** A new command on [id]. It replaces the one before. */
internal fun HouseUiState.withCommand(id: String, target: HouseValue, attempt: Long): HouseUiState {
    val reported = rooms.settable(id) ?: return this
    val before = pending[id]
    val failed = unchanged[id]
    val earlier = before?.let { it.superseded + it.target } ?: failed?.let { it.superseded + it.target }
    return copy(
        askingId = askingId.takeIf { it != id },
        pending = pending + (id to PendingChange(target, reported, attempt, earlier.orEmpty() - target)),
        unchanged = unchanged - id,
    )
}

/** Time is up for command [attempt], or it could not be passed on. Nothing happens when a newer one replaced it. */
internal fun HouseUiState.withoutAnswer(id: String, attempt: Long): HouseUiState {
    val change = pending[id]?.takeIf { it.attempt == attempt } ?: return this
    val rest = copy(pending = pending - id)
    val now = rooms.settable(id)
    return if (now == null || now == change.target) {
        rest
    } else {
        rest.copy(unchanged = unchanged + (id to Unchanged(change.target, now, change.superseded)))
    }
}

/** The user turned to something else: no question, note or target of this room is there when they come back. */
internal fun HouseUiState.leftRoom(): HouseUiState =
    copy(pageId = null, askingId = null, pending = emptyMap(), unchanged = emptyMap())
