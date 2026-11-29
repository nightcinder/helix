package com.onyxlens.helix.ui.spatial

import com.onyxlens.helix.core.spatial.SpatialPanelId
import com.onyxlens.helix.ui.state.defaultSpatialPanels
import org.junit.Assert.assertEquals
import org.junit.Test

class SpatialWingLayoutTest {
    @Test
    fun wingsTurn15DegreesTowardTheViewer() {
        assertEquals(15f, WING_YAW_DEGREES, 0f)
    }

    @Test
    fun defaultPanelConfigMirrorsTheWingYaw() {
        val panels = defaultSpatialPanels()
        assertEquals(WING_YAW_DEGREES, panels.getValue(SpatialPanelId.LEFT_TERMINAL).yawDegrees, 0f)
        assertEquals(-WING_YAW_DEGREES, panels.getValue(SpatialPanelId.RIGHT_WORKSPACE).yawDegrees, 0f)
    }
}
