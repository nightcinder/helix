package com.onyxlens.helix.testmode

import android.app.Application
import android.content.Intent
import android.util.Log
import com.onyxlens.helix.di.AppContainer

/**
 * Debug-only test mode: starts Helix signed in with a fake session and fake data, with no passkey, no password
 * manager and no network. Lives in `src/debug`; the release source set has an inert stand-in, so release builds
 * cannot reach it.
 *
 * Start it with `adb shell am start -n com.onyxlens.helix/.MainActivity --ez helix.test.mode true`
 * (force-stop the app first: the container is built once per process). `--es helix.test.display_name "URXR ONE"`
 * also renames the first presentation display; see [NamedDisplayProbe].
 */
object TestMode {
    private const val TAG = "HelixTestMode"
    const val EXTRA_MODE = "helix.test.mode"
    const val EXTRA_DISPLAY_NAME = "helix.test.display_name"

    fun isRequested(intent: Intent?): Boolean = intent?.getBooleanExtra(EXTRA_MODE, false) == true

    fun displayNameOverride(intent: Intent?): String? =
        intent?.getStringExtra(EXTRA_DISPLAY_NAME)?.trim()?.takeIf { it.isNotEmpty() }

    fun wrap(base: AppContainer, application: Application, launchIntent: Intent?): AppContainer {
        if (!isRequested(launchIntent)) return base
        Log.i(TAG, "Test mode on: fake session and data, display name override ${displayNameOverride(launchIntent)}")
        return TestAppContainer(base, application, displayNameOverride(launchIntent))
    }
}
