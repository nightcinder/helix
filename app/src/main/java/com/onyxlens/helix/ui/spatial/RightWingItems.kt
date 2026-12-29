package com.onyxlens.helix.ui.spatial

import com.onyxlens.helix.ui.cockpit.sidePanelVisible
import com.onyxlens.helix.ui.panels.PanelNavState
import com.onyxlens.helix.ui.panels.RightWing
import com.onyxlens.helix.ui.panels.WingSlot
import com.onyxlens.helix.ui.panels.pressRightWing
import com.onyxlens.helix.ui.settings.SettingsState

/**
 * The dock items of Full Space that share the right wing: Workspace, House and the bell. The wing stays as the user
 * left it also while a video is watched.
 *
 * [settings] lie over what the wing shows, and open it when it is hidden. None of the items is lit then, and the first
 * press brings back what they cover. [nav] is read when the place changes, because the dock keeps old items.
 */
internal class RightWingItems(
    private val nav: () -> PanelNavState,
    requested: Boolean,
    private val settings: SettingsState,
    private val onChange: (nav: PanelNavState, wingVisible: Boolean) -> Unit,
) {
    val wingVisible: Boolean = settings.isOpen || sidePanelVisible(requested)

    /** Whether one of the items is in view, and not Settings over it. */
    private val itemInView = wingVisible && !settings.isOpen

    val alertsSelected: Boolean
        get() = itemInView && nav().rightSlot == WingSlot.DEFAULT && nav().alertsInWing

    fun isSelected(wing: RightWing): Boolean =
        itemInView && nav().rightSlot == WingSlot.DEFAULT && nav().rightWing == wing

    fun press(wing: RightWing) = settings.leave {
        val current = nav()
        if (current.rightSlot != WingSlot.DEFAULT) {
            // A media or Edge panel fills the wing; a dock press asks for the wing's own content instead.
            onChange(current.selectRightSlot(WingSlot.DEFAULT, house = wing == RightWing.HOUSE), true)
        } else {
            val after = pressRightWing(current, wing, itemInView)
            onChange(after.nav, after.visible)
        }
    }

    /** [then] runs once the alerts are in front. */
    fun pressAlerts(then: () -> Unit = {}) = settings.leave {
        onChange(nav().showAlerts(), true)
        then()
    }
}
