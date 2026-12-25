package com.onyxlens.helix.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf

/** Opens a page of the settings that belong to the layout around it. Set by [CanOpenSettings]. */
val LocalOpenSettings = staticCompositionLocalOf<(SettingsSection) -> Unit> { {} }

/** Lets [content], such as the launch screen of the stream, open the settings with [open]. */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun CanOpenSettings(open: (SettingsSection) -> Unit, content: @Composable () -> Unit) {
    val latest by rememberUpdatedState(open)
    // One and the same function for good: another one would compose the running stream again.
    val stable = remember { { section: SettingsSection -> latest(section) } }
    CompositionLocalProvider(LocalOpenSettings provides stable, content = content)
}
