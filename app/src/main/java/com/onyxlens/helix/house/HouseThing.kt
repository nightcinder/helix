package com.onyxlens.helix.house

import androidx.compose.runtime.Immutable

/** Something that was asked of a tile or room. [attempt] tells it from every other command. */
@Immutable
data class HouseCommand(val target: HouseValue, val attempt: Long)

/**
 * Everything about one tile or room that can be set: what it is, what was asked of it and what came of that. The
 * window and every check read this and nothing else. Each function below is one event, and only these change it.
 */
@Immutable
data class HouseThing(
    /** What the house last said that it is. */
    val reported: HouseValue,
    /** False: the house has nothing to say about it now, so it shows no value and cannot be set. */
    val answers: Boolean = true,
    /** The newest command, until it is settled. */
    val going: HouseCommand? = null,
    /** Commands before [going] that the house may still report. That report is no answer to a newer command. */
    val older: List<HouseCommand> = emptyList(),
    /** The target of the last command, when it was not reached. */
    val failed: HouseValue? = null,
) {
    /** What to draw: where the newest command goes, else what the house said. */
    val shown: HouseValue? get() = if (answers) going?.target ?: reported else null

    /**
     * The target that was not reached, for the note and for Retry. There is none while the thing is at that value, but
     * a late report of an older command can still take it away from there, and then this tells.
     */
    val failure: HouseValue? get() = failed.takeIf { answers && it != reported }

    /** A new command. It replaces the one before, which may have gone out already. */
    fun asked(command: HouseCommand): HouseThing =
        copy(going = command, older = older + listOfNotNull(going), failed = null)

    /** The house says that it is [now]. */
    fun heard(now: HouseValue): HouseThing {
        // Not a word about this one. This comes first: a command back to the old value starts at its target.
        if (now == reported) return copy(answers = true)
        val late = older.firstOrNull { it.target == now }
        val next = copy(reported = now, answers = true)
        return when {
            going?.target == now -> next.copy(going = null)
            late != null -> next.copy(older = older - late, failed = failed.takeIf { it != now })
            // Another value than was asked for. It is what the thing is, so it is what shows.
            going != null -> next.copy(going = null, older = older + going)
            // A failure stays until it is made good. One that never showed, because the thing was there, is over.
            else -> next.copy(failed = failed.takeIf { it != now && it != reported })
        }
    }

    /** The house stopped answering for it. What was asked of it stays: it can come back. */
    fun silent(): HouseThing = copy(answers = false)

    /** Time is up for this command, or it could not be passed on. Nothing happens when it is not the newest. */
    fun unanswered(attempt: Long): HouseThing {
        val command = going?.takeIf { it.attempt == attempt } ?: return this
        return copy(going = null, older = older + command, failed = command.target)
    }

    /** So long after a command, a report of its target is no longer about that command. */
    fun forgotten(attempt: Long): HouseThing = copy(older = older.filter { it.attempt != attempt })

    /** Whether a report of [now] is about none of the commands: somebody else set it. */
    fun setElsewhere(now: HouseValue?): Boolean =
        now != null && now != reported && going == null && older.none { it.target == now }
}
