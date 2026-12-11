package com.onyxlens.helix.testmode

import android.app.Application
import android.content.Intent
import com.onyxlens.helix.di.AppContainer

/**
 * Release stand-in for the debug-only test mode (`src/debug`). It never wraps anything, so release builds
 * contain no fake session, no fake data and no display-name override.
 */
@Suppress("UNUSED_PARAMETER")
object TestMode {
    fun wrap(base: AppContainer, application: Application, launchIntent: Intent?): AppContainer = base
}
