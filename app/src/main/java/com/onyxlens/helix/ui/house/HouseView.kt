package com.onyxlens.helix.ui.house

import androidx.compose.runtime.Immutable
import com.onyxlens.helix.house.HouseUiState
import com.onyxlens.helix.house.HouseViewModel

/** What every part of the window needs. [quiet] leaves out the fill of what is off, for a view of all rooms. */
@Immutable
internal data class HouseView(val state: HouseUiState, val house: HouseViewModel, val quiet: Boolean)
