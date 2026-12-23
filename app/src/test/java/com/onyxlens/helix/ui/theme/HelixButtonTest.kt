package com.onyxlens.helix.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class HelixButtonTest {
    private val scheme = HelixColorScheme

    @Test
    fun primary_isTheActionFillWithDarkText() {
        val c = helixButtonColors(HelixButtonVariant.Primary, scheme)
        assertEquals(HelixAction, c.container)
        assertEquals(HelixOnAction, c.content)
    }

    @Test
    fun secondary_isTheTonalFillWithoutAccent() {
        val c = helixButtonColors(HelixButtonVariant.Secondary, scheme)
        assertEquals(HelixControl, c.container)
        assertEquals(HelixText, c.content)
    }

    @Test
    fun tertiary_isQuietTextOnly() {
        val c = helixButtonColors(HelixButtonVariant.Tertiary, scheme)
        assertEquals(Color.Transparent, c.container)
        assertEquals(HelixTextStrong, c.content)
    }

    @Test
    fun destructive_isTextOnlyInErrorColour() {
        val c = helixButtonColors(HelixButtonVariant.Destructive, scheme)
        assertEquals(Color.Transparent, c.container)
        assertEquals(HelixError, c.content)
    }

    @Test
    fun destructiveConfirm_usesTheErrorContainerPair() {
        val c = helixButtonColors(HelixButtonVariant.DestructiveConfirm, scheme)
        assertEquals(HelixErrorContainer, c.container)
        assertEquals(scheme.onErrorContainer, c.content)
    }

    @Test
    fun onlyPrimaryDefaultsToTheLargeSize() {
        assertEquals(HelixButtonSize.Large, HelixButtonVariant.Primary.defaultSize())
        HelixButtonVariant.entries.filter { it != HelixButtonVariant.Primary }.forEach {
            assertEquals(HelixButtonSize.Medium, it.defaultSize())
        }
        assertEquals(56f, HelixButtonSize.Large.height.value)
        assertEquals(48f, HelixButtonSize.Medium.height.value)
    }

    @Test
    fun pendingButtonIsNotInteractive() {
        assertEquals(true, helixButtonInteractive(enabled = true, pending = false))
        assertEquals(false, helixButtonInteractive(enabled = true, pending = true))
        assertEquals(false, helixButtonInteractive(enabled = false, pending = false))
    }

    @Test
    fun disabledContent_isOnSurfaceAt38Percent() {
        val c = helixButtonColors(HelixButtonVariant.Primary, scheme)
        assertEquals(HelixText.copy(alpha = 0.38f), c.disabledContent)
    }

    @Test
    fun primaryIs48OnAPhoneAnd56OnXr() {
        assertEquals(HelixButtonSize.Medium, HelixButtonVariant.Primary.defaultSize(HelixFormFactor.Phone))
        assertEquals(HelixButtonSize.Large, HelixButtonVariant.Primary.defaultSize(HelixFormFactor.Xr))
        assertEquals(48f, HelixButtonVariant.Primary.defaultSize(HelixFormFactor.Phone).height.value)
        assertEquals(56f, HelixButtonVariant.Primary.defaultSize(HelixFormFactor.Xr).height.value)
    }

    @Test
    fun nonPrimaryVariantsStay48OnBothFormFactors() {
        HelixButtonVariant.entries.filter { it != HelixButtonVariant.Primary }.forEach {
            assertEquals(HelixButtonSize.Medium, it.defaultSize(HelixFormFactor.Phone))
            assertEquals(HelixButtonSize.Medium, it.defaultSize(HelixFormFactor.Xr))
        }
    }
}
