package com.onyxlens.helix.ui.house

import com.onyxlens.helix.house.LevelKind

/** One line about a room for the rail. [lamp] is the kind of a lamp that is on there, for the colour of the dot. */
internal data class RoomSummary(val text: String, val warning: Boolean = false, val lamp: LevelKind? = null)
