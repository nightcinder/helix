package com.onyxlens.helix.spatial

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Calls [onChange] on the main thread when a display appears or goes away while the owner is started. Glasses
 * plugged in with the app open may bring only this event: no USB attach intent and no resume. Changes made while
 * the owner is stopped are not reported; the owner checks again when it resumes.
 */
class ExternalDisplayWatcher(context: Context, private val onChange: () -> Unit) : DefaultLifecycleObserver {
    private val displayManager = context.getSystemService(DisplayManager::class.java)

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = onChange()
        override fun onDisplayRemoved(displayId: Int) = onChange()
        override fun onDisplayChanged(displayId: Int) = Unit
    }

    override fun onStart(owner: LifecycleOwner) {
        displayManager?.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    override fun onStop(owner: LifecycleOwner) {
        displayManager?.unregisterDisplayListener(listener)
    }
}
