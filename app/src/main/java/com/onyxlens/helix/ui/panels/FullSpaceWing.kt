@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.panels

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.onyxlens.helix.ui.cockpit.EmbeddedMediaHost
import com.onyxlens.helix.ui.cockpit.mediaAfterPress
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.DesktopViewModel

/** Which wing of Full Space a [FullSpaceWingPanel] draws. */
internal enum class WingSide { LEFT, RIGHT }

/**
 * One wing of Full Space: its [WingHeader] and the panel its slot holds. [defaultContent] draws the wing's own
 * content (Terminal on the left, Workspace or House on the right).
 */
@Suppress("LongParameterList")
@Composable
internal fun FullSpaceWingPanel(
    side: WingSide,
    nav: PanelNavState,
    onNavChange: (PanelNavState) -> Unit,
    houseEnabled: Boolean,
    mediaHost: EmbeddedMediaHost,
    onOpenSettings: () -> Unit,
    dashboardViewModel: DashboardViewModel,
    desktopViewModel: DesktopViewModel?,
    modifier: Modifier = Modifier,
    defaultContent: @Composable (Modifier) -> Unit,
) {
    val left = side == WingSide.LEFT
    val choices = if (left) leftWingChoices() else rightWingChoices(houseEnabled)
    val selected = if (left) nav.leftWingChoice() else nav.rightWingChoice(houseEnabled)
    Column(modifier = modifier) {
        WingHeader(
            choices = choices,
            selected = selected,
            onSelect = { choice ->
                onNavChange(
                    if (left) {
                        nav.selectLeftSlot(choice.slot)
                    } else {
                        nav.selectRightSlot(choice.slot, house = choice.house)
                    },
                )
            },
        )
        val contentModifier = Modifier.weight(1f)
        when (if (left) nav.leftSlot else nav.rightSlot) {
            WingSlot.MEDIA -> SlotMediaPanel(
                host = mediaHost,
                onOpenSettings = onOpenSettings,
                modifier = contentModifier,
            )
            WingSlot.EDGE -> SlotEdgePanel(
                dashboardViewModel = dashboardViewModel,
                desktopViewModel = desktopViewModel,
                modifier = contentModifier,
            )
            WingSlot.DEFAULT -> defaultContent(contentModifier)
        }
    }
}

/** What a Full Space Media dock press changes: a wing's slot, or the floating Media panel. */
internal data class FullSpaceMediaPress(val nav: PanelNavState, val floatingMediaOpen: Boolean?)

/**
 * A Media dock press in Full Space. A wing that holds Media gives it back to the wing's own content (House stays
 * House); without one in a wing, the floating Media panel is toggled.
 */
internal fun fullSpaceMediaPress(
    nav: PanelNavState,
    mediaPanelVisible: Boolean,
    watching: Boolean,
): FullSpaceMediaPress = if (nav.mediaInWing) {
    FullSpaceMediaPress(nav.closeSlot(WingSlot.MEDIA), floatingMediaOpen = null)
} else {
    FullSpaceMediaPress(nav, floatingMediaOpen = mediaAfterPress(mediaPanelVisible, watching))
}
