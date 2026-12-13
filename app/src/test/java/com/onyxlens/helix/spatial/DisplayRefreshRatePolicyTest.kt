package com.onyxlens.helix.spatial

import com.onyxlens.helix.core.spatial.WorkspaceDisplayBackend
import com.onyxlens.helix.ui.stream.streamSurfaceFrameRateTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayRefreshRatePolicyTest {

    private fun modesAt1080p(vararg rates: Float): List<DisplayModeCandidate> =
        rates.mapIndexed { idx, hz ->
            DisplayModeCandidate(
                modeId = idx + 1,
                width = 1920,
                height = 1080,
                refreshRate = hz,
            )
        }

    @Test
    fun selectRefreshRate_urxr_60_72_90_120_picks90Hz() {
        val modes = modesAt1080p(60f, 72f, 90f, 120f)
        val result = DisplayRefreshRatePolicy.selectRefreshRate(
            modes = modes,
            capabilities = DisplayRefreshCapabilities(isUrxrDisplay = true),
        )

        assertTrue(result is RefreshRateSelection.WindowDisplayMode)
        val selected = (result as RefreshRateSelection.WindowDisplayMode).mode
        assertEquals(3, selected.modeId)
        assertEquals(90f, selected.refreshRate)
    }

    @Test
    fun selectRefreshRate_urxr_60_72_120_picks72HzNot120() {
        val modes = modesAt1080p(60f, 72f, 120f)
        val result = DisplayRefreshRatePolicy.selectRefreshRate(
            modes = modes,
            capabilities = DisplayRefreshCapabilities(isUrxrDisplay = true),
        )

        assertTrue(result is RefreshRateSelection.WindowDisplayMode)
        val selected = (result as RefreshRateSelection.WindowDisplayMode).mode
        assertEquals(2, selected.modeId)
        assertEquals(72f, selected.refreshRate)
    }

    @Test
    fun selectRefreshRate_urxr_60_72_picks72Hz() {
        val modes = modesAt1080p(60f, 72f)
        val result = DisplayRefreshRatePolicy.selectRefreshRate(
            modes = modes,
            capabilities = DisplayRefreshCapabilities(isUrxrDisplay = true),
        )

        assertTrue(result is RefreshRateSelection.WindowDisplayMode)
        assertEquals(72f, (result as RefreshRateSelection.WindowDisplayMode).mode.refreshRate)
    }

    @Test
    fun selectRefreshRate_urxr_only120_leavesDefault() {
        val modes = modesAt1080p(120f)
        val result = DisplayRefreshRatePolicy.selectRefreshRate(
            modes = modes,
            capabilities = DisplayRefreshCapabilities(isUrxrDisplay = true),
        )

        assertEquals(RefreshRateSelection.LeaveDefault, result)
    }

    @Test
    fun selectRefreshRate_urxr_ultrawideWith120_picks90Ultrawide() {
        val modes = listOf(
            DisplayModeCandidate(modeId = 1, width = 1920, height = 1080, refreshRate = 120f),
            DisplayModeCandidate(modeId = 2, width = 3840, height = 1200, refreshRate = 60f),
            DisplayModeCandidate(modeId = 3, width = 3840, height = 1200, refreshRate = 90f),
            DisplayModeCandidate(modeId = 4, width = 3840, height = 1200, refreshRate = 120f),
        )
        val result = DisplayRefreshRatePolicy.selectRefreshRate(
            modes = modes,
            capabilities = DisplayRefreshCapabilities(isUrxrDisplay = true),
        )

        assertTrue(result is RefreshRateSelection.WindowDisplayMode)
        val selected = (result as RefreshRateSelection.WindowDisplayMode).mode
        assertEquals(3, selected.modeId)
        assertEquals(3840, selected.width)
        assertEquals(90f, selected.refreshRate)
    }

    @Test
    fun selectRefreshRate_urxr_fractional90HzWithinTolerance_beats89AndRejects120() {
        val modes = modesAt1080p(59.94f, 89.94f, 90.04f, 120f)
        val result = DisplayRefreshRatePolicy.selectRefreshRate(
            modes = modes,
            capabilities = DisplayRefreshCapabilities(isUrxrDisplay = true),
        )

        assertTrue(result is RefreshRateSelection.WindowDisplayMode)
        assertEquals(90.04f, (result as RefreshRateSelection.WindowDisplayMode).mode.refreshRate)
    }

    @Test
    fun selectRefreshRate_auraWithoutOpenXrOverride_leavesDefaultEvenWhen120Present() {
        val modes = modesAt1080p(60f, 72f, 90f, 120f)
        val result = DisplayRefreshRatePolicy.selectRefreshRate(
            modes = modes,
            capabilities = DisplayRefreshCapabilities(
                hasAndroidXrFeature = true,
                hasOpenXrRefreshRateOverride = false,
                openXrSupportedRefreshRatesHz = listOf(72f, 90f, 120f),
            ),
        )

        assertEquals(RefreshRateSelection.LeaveDefault, result)
    }

    @Test
    fun selectRefreshRate_auraWithOpenXrOverride_60_72_90_120_picks90Hz() {
        val result = DisplayRefreshRatePolicy.selectRefreshRate(
            modes = modesAt1080p(72f),
            capabilities = DisplayRefreshCapabilities(
                hasAndroidXrFeature = true,
                hasOpenXrRefreshRateOverride = true,
                openXrSupportedRefreshRatesHz = listOf(60f, 72f, 90f, 120f),
            ),
        )

        assertEquals(RefreshRateSelection.OpenXrRefreshRate(90f), result)
    }

    @Test
    fun selectRefreshRate_auraWithOpenXrOverride_60_72_picks72Hz() {
        val result = DisplayRefreshRatePolicy.selectRefreshRate(
            modes = modesAt1080p(72f),
            capabilities = DisplayRefreshCapabilities(
                hasAndroidXrFeature = true,
                hasOpenXrRefreshRateOverride = true,
                openXrSupportedRefreshRatesHz = listOf(60f, 72f),
            ),
        )

        assertEquals(RefreshRateSelection.OpenXrRefreshRate(72f), result)
    }

    @Test
    fun selectRefreshRate_auraWithOpenXrOverride_only120_leavesDefault() {
        val result = DisplayRefreshRatePolicy.selectRefreshRate(
            modes = modesAt1080p(72f),
            capabilities = DisplayRefreshCapabilities(
                hasAndroidXrFeature = true,
                hasOpenXrRefreshRateOverride = true,
                openXrSupportedRefreshRatesHz = listOf(120f),
            ),
        )

        assertEquals(RefreshRateSelection.LeaveDefault, result)
    }

    @Test
    fun selectRefreshRate_phone_60_72_90_120_leavesDefault() {
        val modes = modesAt1080p(60f, 72f, 90f, 120f)
        val result = DisplayRefreshRatePolicy.selectRefreshRate(
            modes = modes,
            capabilities = DisplayRefreshCapabilities(
                hasAndroidXrFeature = false,
                isUrxrDisplay = false,
            ),
        )

        assertEquals(RefreshRateSelection.LeaveDefault, result)
    }

    @Test
    fun buildRefreshCapabilities_phoneDefaultDisplayWithUsbUrxrAttached_keepsPhoneDefault() {
        val caps = DisplayRefreshRatePolicy.buildRefreshCapabilities(
            backend = WorkspaceDisplayBackend.Urxr3Dof(
                vendorName = "URXR",
                vendorId = 0x371A,
                productId = 0x0101,
                viaUsb = true,
            ),
            windowDisplayId = 0,
            windowDisplayName = "Built-in Screen",
            defaultDisplayId = 0,
        )

        assertFalse(caps.hasAndroidXrFeature)
        assertFalse(caps.isUrxrDisplay)
    }

    @Test
    fun buildRefreshCapabilities_externalDisplayWithUsbUrxrAttached_targetsUrxrDisplay() {
        val caps = DisplayRefreshRatePolicy.buildRefreshCapabilities(
            backend = WorkspaceDisplayBackend.Urxr3Dof(
                vendorName = "URXR",
                vendorId = 0x371A,
                productId = 0x0101,
                viaUsb = true,
            ),
            windowDisplayId = 2,
            windowDisplayName = "HDMI",
            defaultDisplayId = 0,
        )

        assertFalse(caps.hasAndroidXrFeature)
        assertTrue(caps.isUrxrDisplay)
    }

    @Test
    fun buildRefreshCapabilities_urxrViaDisplayEdid_matchesOnlyGlassesDisplay() {
        val backend = WorkspaceDisplayBackend.Urxr3Dof(
            vendorName = "URXR",
            viaUsb = false,
            displayId = 37,
            displayName = "URXR ONE",
        )

        val onGlasses = DisplayRefreshRatePolicy.buildRefreshCapabilities(
            backend = backend,
            windowDisplayId = 37,
            windowDisplayName = "URXR ONE",
            defaultDisplayId = 0,
        )
        val onPhone = DisplayRefreshRatePolicy.buildRefreshCapabilities(
            backend = backend,
            windowDisplayId = 0,
            windowDisplayName = "Built-in Screen",
            defaultDisplayId = 0,
        )

        assertTrue(onGlasses.isUrxrDisplay)
        assertFalse(onPhone.isUrxrDisplay)
    }

    @Test
    fun buildRefreshCapabilities_androidXrSpatial_setsXrFeatureFlagOnly() {
        val caps = DisplayRefreshRatePolicy.buildRefreshCapabilities(
            backend = WorkspaceDisplayBackend.AndroidXrSpatial(hasSpatialApi = true, hasOpenXrApi = true),
            windowDisplayId = 0,
            windowDisplayName = "Built-in Screen",
        )

        assertTrue(caps.hasAndroidXrFeature)
        assertFalse(caps.isUrxrDisplay)
        assertFalse(caps.hasOpenXrRefreshRateOverride)
    }

    @Test
    fun streamSurfaceFrameRateTarget_returnsPositiveFloatOrNull() {
        assertEquals(60f, streamSurfaceFrameRateTarget(60))
        assertEquals(72f, streamSurfaceFrameRateTarget(72))
        assertEquals(90f, streamSurfaceFrameRateTarget(90))
        assertNull(streamSurfaceFrameRateTarget(0))
        assertNull(streamSurfaceFrameRateTarget(-60))
    }
}
