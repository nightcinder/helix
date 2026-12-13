package com.onyxlens.helix.baselineprofile

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Macrobenchmark for measuring cold startup and first-scroll frame timing on the profileable
 * `benchmark` build type (never `debug`).
 */
@RunWith(AndroidJUnit4::class)
class StartupAndScrollBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun coldStartupAndFirstScroll() {
        benchmarkRule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            startupMode = StartupMode.COLD,
            iterations = ITERATIONS,
        ) {
            pressHome()
            startActivityAndWait()
            device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).depth(0)), STARTUP_TIMEOUT_MS)
            device.waitForIdle()

            device.findObject(By.text("Workspace"))?.let { tab ->
                tab.click()
                device.waitForIdle()
            }

            device.findObject(By.scrollable(true))?.let { scrollable ->
                scrollable.setGestureMargin(device.displayWidth / GESTURE_MARGIN_DIVISOR)
                scrollable.fling(Direction.DOWN)
                device.waitForIdle()
            }
        }
    }

    private companion object {
        const val TARGET_PACKAGE = "com.onyxlens.helix"
        const val ITERATIONS = 5
        const val STARTUP_TIMEOUT_MS = 10_000L
        const val GESTURE_MARGIN_DIVISOR = 5
    }
}
