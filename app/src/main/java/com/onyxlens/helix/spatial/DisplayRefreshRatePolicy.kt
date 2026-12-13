package com.onyxlens.helix.spatial

import android.app.Activity
import android.view.Display
import androidx.compose.ui.Modifier
import androidx.compose.ui.preferredFrameRate
import com.onyxlens.helix.core.spatial.DisplayBackendDetector
import com.onyxlens.helix.core.spatial.WorkspaceDisplayBackend

/**
 * Runtime capabilities used to pick a display refresh rate per device without hard-coded device models.
 */
data class DisplayRefreshCapabilities(
    val hasAndroidXrFeature: Boolean = false,
    val hasOpenXrRefreshRateOverride: Boolean = false,
    val isUrxrDisplay: Boolean = false,
    val openXrSupportedRefreshRatesHz: List<Float> = emptyList(),
)

/**
 * Target refresh-rate action for a window or XR session.
 */
sealed interface RefreshRateSelection {
    /** Keep the system/platform default refresh rate untouched. */
    data object LeaveDefault : RefreshRateSelection

    /** Request a specific Android [Display.Mode] via `WindowManager.LayoutParams.preferredDisplayModeId`. */
    data class WindowDisplayMode(val mode: DisplayModeCandidate) : RefreshRateSelection

    /** Request an OpenXR display refresh rate when the XR runtime exposes an override API. */
    data class OpenXrRefreshRate(val refreshRateHz: Float) : RefreshRateSelection
}

/**
 * Per-device display refresh-rate selection policy.
 *
 * - Android XR (e.g., XREAL Aura): requests an OpenXR refresh-rate override if the runtime exposes one
 *   (up to [AURA_DESIGN_REFRESH_RATE_HZ]); otherwise leaves the platform default (72 Hz on stock Aura) untouched.
 *   Pinned `androidx.xr.scenecore:1.0.0` / `androidx.xr.runtime:1.0.0` / `androidx.xr.compose:1.0.0-rc01`
 *   do not expose a panel/session refresh-rate override API, so [hasOpenXrRefreshRateOverride] is `false`.
 * - URXR glasses: picks the highest supported [DisplayModeCandidate] at or below [URXR_DESIGN_REFRESH_RATE_HZ]
 *   (90 Hz), preserving ultrawide `3840x1200` > `1920x1200` > largest pixel area priority.
 * - Phones and generic 2D displays: leaves the platform default untouched.
 */
object DisplayRefreshRatePolicy {
    const val AURA_DESIGN_REFRESH_RATE_HZ = 90f
    const val URXR_DESIGN_REFRESH_RATE_HZ = 90f
    const val REFRESH_RATE_TOLERANCE_HZ = 0.5f

    private const val ULTRAWIDE_WIDTH = 3840
    private const val SINGLE_EYE_WIDTH = 1920
    private const val GLASSES_HEIGHT = 1200
    private const val TIER_ULTRAWIDE = 2
    private const val TIER_WUXGA = 1
    private const val TIER_OTHER = 0

    private val modeComparator = Comparator<DisplayModeCandidate> { a, b ->
        val tierCmp = resolutionTier(a).compareTo(resolutionTier(b))
        if (tierCmp != 0) {
            tierCmp
        } else {
            val areaCmp = pixelArea(a).compareTo(pixelArea(b))
            if (areaCmp != 0) areaCmp else a.refreshRate.compareTo(b.refreshRate)
        }
    }

    private fun resolutionTier(mode: DisplayModeCandidate): Int = when {
        mode.width == ULTRAWIDE_WIDTH && mode.height == GLASSES_HEIGHT -> TIER_ULTRAWIDE
        mode.width == SINGLE_EYE_WIDTH && mode.height == GLASSES_HEIGHT -> TIER_WUXGA
        else -> TIER_OTHER
    }

    private fun pixelArea(mode: DisplayModeCandidate): Long =
        mode.width.toLong() * mode.height.toLong()

    private fun isWithinRateCap(refreshRateHz: Float, maxRefreshRateHz: Float?): Boolean {
        val valid = refreshRateHz.isFinite() && refreshRateHz > 0f
        return valid && (maxRefreshRateHz == null || refreshRateHz <= maxRefreshRateHz + REFRESH_RATE_TOLERANCE_HZ)
    }

    /**
     * Selects the highest-priority [DisplayModeCandidate] at or below [maxRefreshRateHz] (if specified).
     * Returns `null` when no supported mode satisfies the cap.
     */
    fun selectBestMode(
        candidates: List<DisplayModeCandidate>,
        maxRefreshRateHz: Float? = null,
    ): DisplayModeCandidate? =
        candidates
            .filter { isWithinRateCap(it.refreshRate, maxRefreshRateHz) }
            .maxWithOrNull(modeComparator)

    /**
     * Pure per-device refresh-rate selection over [modes] and runtime [capabilities].
     */
    fun selectRefreshRate(
        modes: List<DisplayModeCandidate>,
        capabilities: DisplayRefreshCapabilities,
    ): RefreshRateSelection = when {
        capabilities.hasAndroidXrFeature -> {
            val overrideRate = if (capabilities.hasOpenXrRefreshRateOverride) {
                capabilities.openXrSupportedRefreshRatesHz
                    .filter { isWithinRateCap(it, AURA_DESIGN_REFRESH_RATE_HZ) }
                    .maxOrNull()
            } else {
                null
            }
            if (overrideRate != null) {
                RefreshRateSelection.OpenXrRefreshRate(overrideRate)
            } else {
                RefreshRateSelection.LeaveDefault
            }
        }

        capabilities.isUrxrDisplay -> {
            val selected = selectBestMode(modes, maxRefreshRateHz = URXR_DESIGN_REFRESH_RATE_HZ)
            if (selected != null) {
                RefreshRateSelection.WindowDisplayMode(selected)
            } else {
                RefreshRateSelection.LeaveDefault
            }
        }

        else -> RefreshRateSelection.LeaveDefault
    }

    /**
     * Maps the detected [WorkspaceDisplayBackend] and the target window's display metadata to
     * [DisplayRefreshCapabilities].
     *
     * Note: when URXR glasses are attached to a phone via USB, `backend` is [WorkspaceDisplayBackend.Urxr3Dof]
     * while the phone's `DEFAULT_DISPLAY` hosts the trackpad deck. Only the non-default glasses display (or a
     * display whose EDID name matches [DisplayBackendDetector.XR_GLASSES_DISPLAY_NAMES]) is treated as URXR so
     * the phone display is never forced.
     */
    fun buildRefreshCapabilities(
        backend: WorkspaceDisplayBackend,
        windowDisplayId: Int,
        windowDisplayName: String?,
        defaultDisplayId: Int = Display.DEFAULT_DISPLAY,
        hasOpenXrRefreshRateOverride: Boolean = false,
        openXrSupportedRefreshRatesHz: List<Float> = emptyList(),
    ): DisplayRefreshCapabilities {
        val hasXrFeature = backend is WorkspaceDisplayBackend.AndroidXrSpatial
        val isUrxrWindow = when {
            hasXrFeature -> false
            DisplayBackendDetector.isXrGlassesDisplayName(windowDisplayName) -> true
            backend is WorkspaceDisplayBackend.Urxr3Dof ->
                windowDisplayId != defaultDisplayId &&
                    (backend.displayId == null || backend.displayId == windowDisplayId)
            else -> false
        }
        return DisplayRefreshCapabilities(
            hasAndroidXrFeature = hasXrFeature,
            hasOpenXrRefreshRateOverride = hasOpenXrRefreshRateOverride,
            isUrxrDisplay = isUrxrWindow,
            openXrSupportedRefreshRatesHz = openXrSupportedRefreshRatesHz,
        )
    }

    fun displayModesOf(display: Display?): List<DisplayModeCandidate> {
        if (display == null) return emptyList()
        return runCatching {
            display.supportedModes.map { mode ->
                DisplayModeCandidate(
                    modeId = mode.modeId,
                    width = mode.physicalWidth,
                    height = mode.physicalHeight,
                    refreshRate = mode.refreshRate,
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Evaluates the refresh-rate policy for [activity]'s current window and applies `preferredDisplayModeId`
     * when targeting a URXR display. Returns the preferred Compose frame rate in Hz when active, or `null`
     * when the platform default should remain untouched (phones and Aura).
     */
    fun applyWindowRefreshRate(
        activity: Activity,
        backend: WorkspaceDisplayBackend,
    ): Float? {
        val display = runCatching { activity.display }.getOrNull() ?: return null
        val capabilities = buildRefreshCapabilities(
            backend = backend,
            windowDisplayId = display.displayId,
            windowDisplayName = runCatching { display.name }.getOrNull(),
        )
        val selection = selectRefreshRate(displayModesOf(display), capabilities)
        val targetMode = (selection as? RefreshRateSelection.WindowDisplayMode)?.mode
        val targetModeId = targetMode?.modeId ?: 0
        val window = activity.window
        if (window != null && window.attributes.preferredDisplayModeId != targetModeId) {
            window.attributes = window.attributes.apply {
                preferredDisplayModeId = targetModeId
            }
        }
        return targetMode?.refreshRate
    }
}

/**
 * Applies a Compose frame-rate hint only when [frameRateHz] is a positive finite override.
 * Returns the modifier unchanged for phones and Android XR defaults.
 */
fun Modifier.preferredWindowFrameRate(frameRateHz: Float?): Modifier =
    if (frameRateHz != null && frameRateHz.isFinite() && frameRateHz > 0f) {
        this.preferredFrameRate(frameRateHz)
    } else {
        this
    }
