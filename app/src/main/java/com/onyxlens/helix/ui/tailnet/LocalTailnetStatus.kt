package com.onyxlens.helix.ui.tailnet

import androidx.compose.runtime.compositionLocalOf
import com.onyxlens.helix.tailnet.TailnetStatus
import kotlinx.coroutines.flow.StateFlow

/** The state of the built-in Tailscale. Null: nobody tells, and no screen shows a line about it. */
val LocalTailnetStatus = compositionLocalOf<StateFlow<TailnetStatus>?> { null }
