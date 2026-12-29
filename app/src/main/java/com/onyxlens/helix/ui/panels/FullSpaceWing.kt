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

/** The result of a wing header choice in Full Space: new nav, and whether the floating Media panel must close. */
internal data class FullSpaceWingSelection(val nav: PanelNavState, val closeFloatingMedia: Boolean)

/** Applies a wing header choice. A wing that takes Media owns the one host, so any floating Media panel closes. */
internal fun fullSpaceSelectWing(nav: PanelNavState, side: WingSide, choice: WingChoice): FullSpaceWingSelection {
    val next = if (side == WingSide.LEFT) {
        nav.selectLeftSlot(choice.slot)
    } else {
        nav.selectRightSlot(choice.slot, house = choice.house)
    }
    return FullSpaceWingSelection(next, closeFloatingMedia = next.mediaInWing)
}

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
    onCloseFloatingMedia: () -> Unit = {},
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
                val selection = fullSpaceSelectWing(nav, side, choice)
                onNavChange(selection.nav)
                if (selection.closeFloatingMedia) onCloseFloatingMedia()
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

/** What a Full Space Media dock press changes: a wing's slot and the floating Media panel. */
internal data class FullSpaceMediaPress(val nav: PanelNavState, val floatingMediaOpen: Boolean)

/**
 * A Media dock press in Full Space, decided by whether Media is rendered ([placement]). A visible wing that holds
 * Media gives it back to the wing's own content (House stays House) and closes any floating Media panel so it cannot
 * reappear later. Media that is on screen in the floating panel closes it. If a wing slot holds Media but the wing is
 * hidden or covered, the press takes the slot back and opens the floating panel so Media shows on the first press.
 * Without Media on screen or in a wing, the floating Media panel is toggled.
 */
internal fun fullSpaceMediaPress(
    nav: PanelNavState,
    mediaPanelVisible: Boolean,
    watching: Boolean,
    placement: MediaPlacementState = mediaPlacementState(
        nav = nav,
        columnOpen = mediaPanelVisible,
        available = true,
        enlarged = watching,
        streamUnderWay = false,
    ),
): FullSpaceMediaPress = when {
    placement.inWing -> FullSpaceMediaPress(nav.closeSlot(WingSlot.MEDIA), floatingMediaOpen = false)
    placement.onScreen -> FullSpaceMediaPress(nav, floatingMediaOpen = false)
    placement.wingOwnsMedia -> FullSpaceMediaPress(nav.closeSlot(WingSlot.MEDIA), floatingMediaOpen = true)
    else -> FullSpaceMediaPress(nav, floatingMediaOpen = mediaAfterPress(mediaPanelVisible, watching))
}
