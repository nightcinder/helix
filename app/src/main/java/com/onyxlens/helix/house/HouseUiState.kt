package com.onyxlens.helix.house

import androidx.compose.runtime.Immutable

enum class HouseLink { CONNECTING, LIVE, UNREACHABLE }

@Immutable
data class HouseUiState(
    val link: HouseLink = HouseLink.CONNECTING,
    val lastUpdateMs: Long? = null,
    /** Helix's own words for why the house is unreachable, without an address. */
    val reason: String? = null,
    /** As the house last reported it. Empty unless [link] is live, so old values cannot be shown as if they were. */
    val rooms: List<HouseRoom> = emptyList(),
    val pickedRoomId: String? = null,
    /** On a narrow screen: the room is open, not the list. */
    val roomOpen: Boolean = false,
    val pageId: String? = null,
    /** The door that asks whether it should really open. */
    val askingId: String? = null,
    /** Every tile and room that can be set, by its id. */
    val things: Map<String, HouseThing> = emptyMap(),
    /** By room: the levels of its dimmable lamps from before its bar for all lights was moved. */
    val balances: Map<String, Map<String, Int>> = emptyMap(),
) {
    val room: HouseRoom? get() = rooms.firstOrNull { it.id == pickedRoomId } ?: rooms.firstOrNull()

    val page: HouseTile.Page? get() = pageId?.let { rooms.tile(it) as? HouseTile.Page }

    /** Null when it is gone, does not answer or cannot be set. */
    fun shown(id: String): HouseValue? = things[id]?.shown

    /** What it was asked to be, until the house answers. */
    fun goingTo(id: String): HouseValue? = things[id]?.takeIf { it.answers }?.going?.target

    /** Something was asked of it that did not happen. */
    fun hasFailed(id: String): Boolean = things[id]?.failure != null

    fun shownPercent(tile: HouseTile.Level): Int = (shown(tile.id) as? HouseValue.Level)?.percent ?: 0
}

internal fun List<HouseRoom>.tile(id: String): HouseTile? =
    firstNotNullOfOrNull { room -> room.tiles.firstOrNull { it.id == id } }

/** What every tile and room says that it is, without those that do not answer or cannot be set. */
private fun List<HouseRoom>.values(): Map<String, HouseValue> = flatMap { room ->
    val tiles = room.tiles.filterNot { it is HouseTile.Level && !it.answers }.map { it.id to it.value }
    tiles + (room.id to room.control?.value)
}.mapNotNull { (id, value) -> value?.let { id to it } }.toMap()

/** The house reported [next]. */
internal fun HouseUiState.withReport(next: List<HouseRoom>): HouseUiState {
    val values = next.values()
    return copy(
        link = HouseLink.LIVE,
        lastUpdateMs = null,
        reason = null,
        rooms = next,
        pageId = pageId?.takeIf { next.tile(it) is HouseTile.Page },
        things = things.mapValues { (id, thing) -> values[id]?.let { thing.heard(it) } ?: thing.silent() } +
            (values - things.keys).mapValues { HouseThing(it.value) },
        balances = balances.filter { (roomId, balance) ->
            val lamps = next.firstOrNull { it.id == roomId }?.dimmableLamps.orEmpty()
            lamps.map { it.id }.toSet() == balance.keys &&
                balance.keys.none { things[it]?.setElsewhere(values[it]) == true }
        },
    ).withTrueQuestion()
}

/** A question about a door is there only as long as the door shows that it is shut. */
private fun HouseUiState.withTrueQuestion(): HouseUiState =
    copy(askingId = askingId?.takeIf { shown(it) == HouseValue.Shut(true) })

private fun HouseUiState.onThing(id: String, event: (HouseThing) -> HouseThing): HouseUiState {
    val thing = things[id] ?: return this
    return copy(things = things + (id to event(thing))).withTrueQuestion()
}

internal fun HouseUiState.withCommand(id: String, command: HouseCommand): HouseUiState =
    onThing(id) { it.asked(command) }

internal fun HouseUiState.withoutAnswer(id: String, attempt: Long): HouseUiState =
    onThing(id) { it.unanswered(attempt) }

internal fun HouseUiState.withForgotten(id: String, attempt: Long): HouseUiState =
    onThing(id) { it.forgotten(attempt) }

/**
 * The user turned to something else, so the page and the question go away. Everything that was asked of the house, and
 * what comes of it, stays with its tile.
 */
internal fun HouseUiState.leftRoom(): HouseUiState = copy(pageId = null, askingId = null)

/** The house is gone, or the user is. Nothing of before counts any more. */
internal fun HouseUiState.withoutHouse(
    link: HouseLink,
    lastUpdateMs: Long?,
    reason: String? = null,
): HouseUiState = leftRoom().copy(
    link = link,
    lastUpdateMs = lastUpdateMs,
    reason = reason,
    rooms = emptyList(),
    things = emptyMap(),
    balances = emptyMap(),
)
