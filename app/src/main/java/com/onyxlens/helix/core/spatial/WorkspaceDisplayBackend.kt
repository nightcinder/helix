package com.onyxlens.helix.core.spatial

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.hardware.usb.UsbManager
import android.view.Display

/**
 * Active spatial / display presentation backend detected for the Helix workspace.
 */
sealed class WorkspaceDisplayBackend {
    abstract val displayLabel: String

    data object Standard2D : WorkspaceDisplayBackend() {
        override val displayLabel: String = "Standard 2D"
    }

    data class ExternalPresentation(
        val displayId: Int? = null,
        val displayName: String? = null,
    ) : WorkspaceDisplayBackend() {
        override val displayLabel: String =
            displayName?.takeIf { it.isNotBlank() }?.let { "External Display ($it)" }
                ?: "External Presentation"
    }

    data class Urxr3Dof(
        val vendorName: String? = null,
        val vendorId: Int? = null,
        val productId: Int? = null,
        /**
         * True when the glasses were identified from a USB device. False when the only signal was the
         * presentation display: with DisplayPort Alt Mode up no USB device enumerates, so the EDID/display
         * name is the only hardware identity available. No vendor/product ids are invented in that case.
         */
        val viaUsb: Boolean = true,
        val displayId: Int? = null,
        val displayName: String? = null,
    ) : WorkspaceDisplayBackend() {
        override val displayLabel: String
            get() {
                val base = vendorName?.takeIf { it.isNotBlank() }?.let { "$it 3DoF XR" }
                    ?: if (viaUsb) "USB 3DoF XR" else "3DoF XR"
                return if (viaUsb) base else "$base via display"
            }
    }

    data class AndroidXrSpatial(
        val hasSpatialApi: Boolean = true,
        val hasOpenXrApi: Boolean = false,
    ) : WorkspaceDisplayBackend() {
        override val displayLabel: String = "Android XR Spatial"
    }
}

data class UsbDeviceDescriptor(
    val vendorId: Int,
    val productId: Int,
    val productName: String? = null,
)

data class ExternalDisplayDescriptor(
    val displayId: Int,
    val name: String? = null,
)

interface DisplayEnvironmentProbe {
    fun hasSystemFeature(featureName: String): Boolean
    fun connectedUsbDevices(): List<UsbDeviceDescriptor>
    fun externalPresentationDisplays(): List<ExternalDisplayDescriptor>
}

class AndroidDisplayEnvironmentProbe(
    context: Context,
) : DisplayEnvironmentProbe {
    private val appContext: Context = context.applicationContext

    override fun hasSystemFeature(featureName: String): Boolean =
        appContext.packageManager.hasSystemFeature(featureName)

    override fun connectedUsbDevices(): List<UsbDeviceDescriptor> {
        val usbManager = appContext.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: return emptyList()
        return usbManager.deviceList.values.map { device ->
            UsbDeviceDescriptor(
                vendorId = device.vendorId,
                productId = device.productId,
                productName = device.productName,
            )
        }
    }

    override fun externalPresentationDisplays(): List<ExternalDisplayDescriptor> {
        val displayManager = appContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            ?: return emptyList()
        return displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .filter { it.displayId != Display.DEFAULT_DISPLAY }
            .map { display ->
                ExternalDisplayDescriptor(
                    displayId = display.displayId,
                    name = display.name,
                )
            }
    }
}

/**
 * Detects the active [WorkspaceDisplayBackend].
 *
 * Detection order is strictly:
 * 1. Android XR platform features (`android.software.xr.api.spatial`, `android.software.xr.api.openxr`)
 *    checked via [PackageManager.hasSystemFeature] BEFORE any USB VID/PID or external display checks.
 * 2. USB-attached 3DoF XR glasses (URXR / XREAL vendor IDs).
 * 3. A presentation display whose EDID/display name identifies XR glasses (URXR ONE and the short,
 *    documented list in [XR_GLASSES_DISPLAY_NAMES]). DisplayPort Alt Mode keeps the USB device from
 *    enumerating, so this branch is the only way to see the glasses while DP Alt Mode is up.
 * 4. Any other external presentation display.
 * 5. Standard 2D adaptive layout fallback.
 */
class DisplayBackendDetector(
    private val probe: DisplayEnvironmentProbe,
) {
    constructor(context: Context) : this(AndroidDisplayEnvironmentProbe(context))

    fun detect(): WorkspaceDisplayBackend {
        // 1. Check Android XR platform features strictly BEFORE any USB VID/PID or display inspection.
        val hasSpatialApi = probe.hasSystemFeature(FEATURE_XR_API_SPATIAL)
        val hasOpenXrApi = probe.hasSystemFeature(FEATURE_XR_API_OPENXR)
        if (hasSpatialApi || hasOpenXrApi) {
            return WorkspaceDisplayBackend.AndroidXrSpatial(
                hasSpatialApi = hasSpatialApi,
                hasOpenXrApi = hasOpenXrApi,
            )
        }

        // 2. USB host 3DoF glasses detection (URXR / XREAL).
        if (probe.hasSystemFeature(PackageManager.FEATURE_USB_HOST)) {
            val matchedGlasses = probe.connectedUsbDevices().firstOrNull { device ->
                device.vendorId in KNOWN_XR_GLASSES_VENDORS
            }
            if (matchedGlasses != null) {
                return WorkspaceDisplayBackend.Urxr3Dof(
                    vendorName = KNOWN_XR_GLASSES_VENDORS[matchedGlasses.vendorId],
                    vendorId = matchedGlasses.vendorId,
                    productId = matchedGlasses.productId,
                )
            }
        }

        val presentationDisplays = probe.externalPresentationDisplays()

        // 3. XR glasses visible only as a presentation display (DP Alt Mode up: no USB enumeration).
        val glassesDisplay = presentationDisplays.firstOrNull { isXrGlassesDisplayName(it.name) }
        if (glassesDisplay != null) {
            return WorkspaceDisplayBackend.Urxr3Dof(
                vendorName = xrGlassesVendorForDisplayName(glassesDisplay.name),
                vendorId = null,
                productId = null,
                viaUsb = false,
                displayId = glassesDisplay.displayId,
                displayName = glassesDisplay.name,
            )
        }

        // 4. Any other external presentation display (wired DP-Alt / casting presentation).
        val presentationDisplay = presentationDisplays.firstOrNull()
        if (presentationDisplay != null) {
            return WorkspaceDisplayBackend.ExternalPresentation(
                displayId = presentationDisplay.displayId,
                displayName = presentationDisplay.name,
            )
        }

        // 5. Default adaptive 2D workspace.
        return WorkspaceDisplayBackend.Standard2D
    }

    companion object {
        const val FEATURE_XR_API_SPATIAL = "android.software.xr.api.spatial"
        const val FEATURE_XR_API_OPENXR = "android.software.xr.api.openxr"

        const val VENDOR_ID_URXR = 0x371A
        const val VENDOR_ID_URXR_DEV = 0x2207
        const val VENDOR_ID_XREAL = 0x3318

        val KNOWN_XR_GLASSES_VENDORS: Map<Int, String> = mapOf(
            VENDOR_ID_URXR to "URXR",
            VENDOR_ID_URXR_DEV to "URXR",
            VENDOR_ID_XREAL to "XREAL",
        )

        /**
         * Presentation display (EDID) names that identify XR glasses, matched exactly after
         * [normaliseDisplayName] (case-insensitive, whitespace collapsed). Deliberately short: this list is
         * what makes the phone a trackpad on a DP Alt Mode attach, so it must not grow to generic monitors.
         * Device evidence: the URXR glasses report 1920x1080@60 as "URXR ONE" on displayId 37.
         */
        val XR_GLASSES_DISPLAY_NAMES: Map<String, String> = mapOf(
            "urxr one" to "URXR",
            "xreal one" to "XREAL",
            "viture one" to "VITURE",
        )

        /** Families that append a model suffix, e.g. "XREAL Air 2 Pro", matched on the leading words. */
        val XR_GLASSES_DISPLAY_NAME_PREFIXES: Map<String, String> = mapOf(
            "xreal air" to "XREAL",
            "nreal air" to "NREAL",
        )

        fun normaliseDisplayName(name: String?): String? =
            name?.trim()?.lowercase()?.replace(Regex("\\s+"), " ")?.trim()

        /** Vendor name for a glasses presentation display, or null when [name] is not a known glasses EDID. */
        fun xrGlassesVendorForDisplayName(name: String?): String? {
            val normalised = normaliseDisplayName(name) ?: return null
            XR_GLASSES_DISPLAY_NAMES[normalised]?.let { return it }
            return XR_GLASSES_DISPLAY_NAME_PREFIXES.entries
                .firstOrNull { normalised.startsWith(it.key) }
                ?.value
        }

        fun isXrGlassesDisplayName(name: String?): Boolean = xrGlassesVendorForDisplayName(name) != null
    }
}
