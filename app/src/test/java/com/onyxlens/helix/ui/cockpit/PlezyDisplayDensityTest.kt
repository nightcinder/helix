package com.onyxlens.helix.ui.cockpit

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager

/**
 * Flutter draws at the density of the context its view was built with. The glasses are another display than the phone,
 * so a view built with the Activity shows Plezy far too large there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h900dp-xxhdpi")
class PlezyDisplayDensityTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun densitiesOfPlezysViews(windowContext: () -> Context): List<Int> {
        lateinit var holder: PlezyViewHolder
        compose.setContent {
            CompositionLocalProvider(LocalContext provides windowContext()) {
                holder = rememberPlezyViewHolder(compose.activity, compose.activity.lifecycle) {}
            }
        }
        compose.waitForIdle()
        // The panel's own view and, inside it, the FlutterView that Flutter reads the density from.
        return listOf(holder.root, holder.root.getChildAt(0)).map { it.resources.displayMetrics.densityDpi }
    }

    @Test
    fun onTheGlasses_plezyIsBuiltAtTheDensityOfTheGlasses() {
        val displays = compose.activity.getSystemService(DisplayManager::class.java)
        val glasses = displays.getDisplay(ShadowDisplayManager.addDisplay("w960dp-h540dp-xhdpi"))
        val glassesContext = compose.activity.createDisplayContext(glasses)

        assertEquals(
            listOf(DisplayMetrics.DENSITY_XHIGH, DisplayMetrics.DENSITY_XHIGH),
            densitiesOfPlezysViews { glassesContext },
        )
    }

    @Test
    fun onThePhone_plezyKeepsTheDensityOfThePhone() {
        assertEquals(
            listOf(DisplayMetrics.DENSITY_XXHIGH, DisplayMetrics.DENSITY_XXHIGH),
            densitiesOfPlezysViews { compose.activity },
        )
    }
}
