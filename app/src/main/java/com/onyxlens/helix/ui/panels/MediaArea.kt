package com.onyxlens.helix.ui.panels

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaState
import com.onyxlens.helix.ui.theme.HelixButton
import com.onyxlens.helix.ui.theme.HelixButtonSize
import com.onyxlens.helix.ui.theme.HelixButtonVariant
import com.onyxlens.helix.ui.theme.HelixIcons

/**
 * Media in a panel of a layout, with the way to its settings under it. YouTube and Plezy fill the panel with their own
 * page and have no settings here, so the button is not there while a video page fills this panel. [onBack] is for a
 * layout where Media covers something; Media itself closes its own page first.
 */
@Suppress("FunctionNaming") // Compose UI conventions.
@Composable
fun MediaArea(
    host: EmbeddedMediaHost,
    state: EmbeddedMediaState,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    BackHandler(enabled = onBack != null) { onBack?.invoke() }
    Column(modifier = modifier) {
        host.Content(state, Modifier.weight(1f).fillMaxWidth())
        if (!host.providesOwnVideoSurface || state.pageInCentre) {
            HelixButton(
                label = "Media settings",
                onClick = state.onOpenSettings,
                variant = HelixButtonVariant.Tertiary,
                size = HelixButtonSize.Medium,
                icon = HelixIcons.Settings,
                modifier = Modifier.align(Alignment.End).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
