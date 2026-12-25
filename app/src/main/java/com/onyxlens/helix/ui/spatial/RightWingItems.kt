package com.onyxlens.helix.ui.spatial

import com.onyxlens.helix.ui.cockpit.MediaSlotMode
import com.onyxlens.helix.ui.cockpit.sidePanelVisible
import com.onyxlens.helix.ui.panels.PanelNavState
import com.onyxlens.helix.ui.panels.RightWing
import com.onyxlens.helix.ui.panels.pressRightWing
import com.onyxlens.helix.ui.settings.SettingsState

/**
 * The dock items of Full Space that share the right wing: Workspace, House and the bell. While a video is watched the
 * wing steps aside, so none of them is lit; a press then chooses what stands there afterwards and never hides it.
 *
 * [settings] lie over what the wing shows, and open it when it is hidden. None of the items is lit then either, and the
 * first press brings back what they cover. Leaving the settings can take an answer first, so [nav] is read when the
 * place changes and not when the item is pressed.
 */
internal class RightWingItems(
    private val nav: () -> PanelNavState,
    requested: Boolean,
    mode: MediaSlotMode,
    private val settings: SettingsState,
    private val onChange: (nav: PanelNavState, wingVisible: Boolean) -> Unit,
) {
    val wingVisible: Boolean = settings.isOpen || sidePanelVisible(requested, mode)

    /** Whether one of the items is in view, and not Settings over it. */
    private val itemInView = wingVisible && !settings.isOpen

    val alertsSelected: Boolean get() = itemInView && nav().alertsInWing

    fun isSelected(wing: RightWing): Boolean = itemInView && nav().rightWing == wing

    fun press(wing: RightWing) = settings.leave {
        val after = pressRightWing(nav(), wing, itemInView)
        onChange(after.nav, after.visible)
    }

    /** [then] runs once the alerts are in front. */
    fun pressAlerts(then: () -> Unit = {}) = settings.leave {
        onChange(nav().showAlerts(), true)
        then()
    }
}
