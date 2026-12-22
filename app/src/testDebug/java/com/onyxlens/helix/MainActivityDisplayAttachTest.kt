package com.onyxlens.helix

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import com.onyxlens.helix.core.spatial.UrxrUsbBulkSpec
import com.onyxlens.helix.testmode.TestMode
import com.onyxlens.helix.ui.state.SpatialViewModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.util.ReflectionHelpers

/** Glasses plugged in while Helix is open: only a display event arrives, with no USB intent and no resume. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityDisplayAttachTest {

    private val application: Application get() = RuntimeEnvironment.getApplication()

    @Test
    fun displayAppearingWhileOpen_detectsTheGlasses_andItsRemovalClearsThem() {
        val intent = Intent(application, MainActivity::class.java).putExtra(TestMode.EXTRA_MODE, true)
        Robolectric.buildActivity(MainActivity::class.java, intent).use { controller ->
            val activity = controller.setup().get()
            val spatial = ViewModelProvider(activity)[SpatialViewModel::class.java]
            waitFor(false) { spatial.uiState.value.isUrxrGlasses }
            assertFalse(spatial.uiState.value.isUrxrGlasses)

            shadowOf(application.packageManager).setSystemFeature(PackageManager.FEATURE_USB_HOST, true)
            val usb = shadowOf(application.getSystemService(Context.USB_SERVICE) as UsbManager)
            val glasses = glassesDevice()
            usb.addOrUpdateUsbDevice(glasses, true)
            val displayId = ShadowDisplayManager.addDisplay("w1920dp-h1080dp")
            waitFor(true) { spatial.uiState.value.isUrxrGlasses }
            assertTrue("glasses must be detected from the display event", spatial.uiState.value.isUrxrGlasses)

            usb.removeUsbDevice(glasses)
            ShadowDisplayManager.removeDisplay(displayId)
            waitFor(false) { spatial.uiState.value.isUrxrGlasses }
            assertFalse("unplugging must end the glasses session", spatial.uiState.value.isUrxrGlasses)
        }
    }

    /** The probe runs on a background dispatcher and reports back on the main looper. */
    private fun waitFor(expected: Boolean, value: () -> Boolean) {
        val deadline = System.currentTimeMillis() + PROBE_TIMEOUT_MS
        do {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(POLL_MS)
        } while (value() != expected && System.currentTimeMillis() < deadline)
    }

    private fun glassesDevice(): UsbDevice {
        val device = ReflectionHelpers.newInstance(UsbDevice::class.java)
        ReflectionHelpers.setField(device, "mName", "/dev/bus/usb/001/002")
        ReflectionHelpers.setField(device, "mVendorId", UrxrUsbBulkSpec.VID)
        ReflectionHelpers.setField(device, "mProductId", UrxrUsbBulkSpec.PID)
        return device
    }

    private companion object {
        const val PROBE_TIMEOUT_MS = 3_000L
        const val POLL_MS = 20L
    }
}
