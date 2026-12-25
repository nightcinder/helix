package com.onyxlens.helix.ui.spatial

import com.onyxlens.helix.ui.cockpit.MediaSlotMode
import com.onyxlens.helix.ui.cockpit.sidePanelVisible
import com.onyxlens.helix.ui.panels.PanelNavState
import com.onyxlens.helix.ui.panels.RightWing
import com.onyxlens.helix.ui.panels.pressRightWing

/**
 * The dock items of Full Space that share the right wing: Workspace, House and the bell. While a video is watched the
 * wing steps aside, so none of them is lit; a press then chooses what stands there afterwards and never hides it.
 */
internal class RightWingItems(
    private val nav: PanelNavState,
    requested: Boolean,
    mode: MediaSlotMode,
    private val onChange: (nav: PanelNavState, wingVisible: Boolean) -> Unit,
) {
    val wingVisible: Boolean = sidePanelVisible(requested, mode)
    val alertsSelected: Boolean = wingVisible && nav.alertsInWing

    fun isSelected(wing: RightWing): Boolean = wingVisible && nav.rightWing == wing

    fun press(wing: RightWing) {
        val after = pressRightWing(nav, wing, wingVisible)
        onChange(after.nav, after.visible)
    }

    fun pressAlerts() = onChange(nav.showAlerts(), true)
}
