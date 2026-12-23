package com.onyxlens.helix

import android.app.Application
import android.content.Intent
import androidx.core.view.WindowCompat
import com.onyxlens.helix.testmode.TestMode
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Helix is always dark, so a phone in light theme must not give it dark, invisible status bar icons. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "notnight")
class SystemBarStyleTest {
    @Test
    fun lightPhoneTheme_keepsLightSystemBarIcons() {
        val application: Application = RuntimeEnvironment.getApplication()
        val intent = Intent(application, MainActivity::class.java).putExtra(TestMode.EXTRA_MODE, true)
        Robolectric.buildActivity(MainActivity::class.java, intent).use { controller ->
            val window = controller.setup().get().window
            val bars = WindowCompat.getInsetsController(window, window.decorView)
            assertFalse("status bar icons must stay light", bars.isAppearanceLightStatusBars)
            assertFalse("navigation bar icons must stay light", bars.isAppearanceLightNavigationBars)
        }
    }
}
