package com.onyxlens.helix.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class HelixShapesTest {
    @Test
    fun cornerScaleIsTheDesignMdScale() {
        assertEquals(
            listOf(8f, 12f, 16f, 24f, 28f),
            listOf(CornerSmall, CornerMedium, CornerLarge, CornerXLarge, CornerDockShell).map { it.value },
        )
    }

    @Test
    fun dockShellIsItsItemRadiusPlusItsPadding() {
        assertEquals(CornerXLarge.value + 4f, CornerDockShell.value)
    }

    @Test
    fun cardsAre12OnAPhoneAnd16OnXr() {
        assertEquals(CornerMedium, HelixFormFactor.Phone.cardCorner())
        assertEquals(CornerLarge, HelixFormFactor.Xr.cardCorner())
    }

    @Test
    fun onlyAndroidXrIsTheXrFormFactor() {
        assertEquals(HelixFormFactor.Xr, helixFormFactor(isAndroidXr = true))
        assertEquals(HelixFormFactor.Phone, helixFormFactor(isAndroidXr = false))
    }
}
