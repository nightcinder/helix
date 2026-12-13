package com.onyxlens.helix.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates an ART Baseline Profile for Helix covering cold startup to the home screen
 * and the first scroll of the main list.
 *
 * Run on a connected device or emulator with:
 * `./gradlew --no-daemon :app:generateBaselineProfile`
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generateStartupAndFirstScroll() {
        rule.collect(
            packageName = TARGET_PACKAGE,
            includeInStartupProfile = true,
        ) {
            pressHome()
            startActivityAndWait()
            device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).depth(0)), STARTUP_TIMEOUT_MS)
            device.waitForIdle()

            // When signed in, move to Workspace if present so the main host/stack list is exercised;
            // when signed out, scroll the sign-in/config list so both paths are warm.
            device.findObject(By.text("Workspace"))?.let { tab ->
                tab.click()
                device.waitForIdle()
            }

            device.findObject(By.scrollable(true))?.let { scrollable ->
                scrollable.setGestureMargin(device.displayWidth / GESTURE_MARGIN_DIVISOR)
                scrollable.fling(Direction.DOWN)
                device.waitForIdle()
                scrollable.fling(Direction.UP)
                device.waitForIdle()
            }
        }
    }

    private companion object {
        const val TARGET_PACKAGE = "com.onyxlens.helix"
        const val STARTUP_TIMEOUT_MS = 10_000L
        const val GESTURE_MARGIN_DIVISOR = 5
    }
}
