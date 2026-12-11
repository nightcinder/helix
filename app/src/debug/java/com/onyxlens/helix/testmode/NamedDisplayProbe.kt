package com.onyxlens.helix.testmode

import com.onyxlens.helix.core.spatial.DisplayEnvironmentProbe
import com.onyxlens.helix.core.spatial.ExternalDisplayDescriptor
import com.onyxlens.helix.core.spatial.UsbDeviceDescriptor

/**
 * Wraps the real probe and reports [displayName] for the first presentation display that is not the default
 * display (the real displayId is kept). Emulator overlay displays have a generic name, so this is how tests
 * stand in for the "URXR ONE" glasses EDID name without loosening the production matching in
 * `DisplayBackendDetector`.
 */
class NamedDisplayProbe(
    private val delegate: DisplayEnvironmentProbe,
    private val displayName: String,
) : DisplayEnvironmentProbe {
    override fun hasSystemFeature(featureName: String): Boolean = delegate.hasSystemFeature(featureName)

    override fun connectedUsbDevices(): List<UsbDeviceDescriptor> = delegate.connectedUsbDevices()

    override fun externalPresentationDisplays(): List<ExternalDisplayDescriptor> =
        delegate.externalPresentationDisplays().mapIndexed { index, display ->
            if (index == 0) display.copy(name = displayName) else display
        }
}
