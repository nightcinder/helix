package com.onyxlens.helix.ui.spatial

import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Regression test for the glasses crash where material3's `ExposedDropdownMenuBox` called `BackHandler` inside the
 * URXR Presentation and no back-press owner existed on that path:
 *
 * `IllegalStateException: No NavigationEventDispatcherOwner was provided via LocalNavigationEventDispatcherOwner
 * and no OnBackPressedDispatcherOwner was provided via LocalOnBackPressedDispatcherOwner.`
 */
class UrxrPresentationOwnerTest {

    // LifecycleRegistry asserts it runs on the main thread; the Android stubs in a JVM test have no Looper.
    @Before
    fun runAsMainThread() {
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
            override fun postToMainThread(runnable: Runnable) = runnable.run()
            override fun isMainThread(): Boolean = true
        })
    }

    @After
    fun resetExecutor() {
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    @Test
    fun ownerSatisfiesOnBackPressedDispatcherOwner() {
        val owner = UrxrPresentationOwner()

        // Checked at runtime, not with `is`, so this stays a real assertion about the contract.
        assertTrue(
            "PresentationOwner must be an OnBackPressedDispatcherOwner or BackHandler cannot resolve an owner",
            OnBackPressedDispatcherOwner::class.java.isInstance(owner),
        )
        owner.destroy()
    }

    @Test
    fun dispatcherRunsBackHandlerCallbackOnceOwnerIsStarted() {
        val owner = UrxrPresentationOwner()
        var pressed = 0
        owner.onBackPressedDispatcher.addCallback(
            owner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    pressed++
                }
            },
        )
        // A callback added while the owner is still CREATED is not enabled until the window is started.
        assertFalse(owner.onBackPressedDispatcher.hasEnabledCallbacks())

        owner.resume()
        // Presentation.onStart() has run by the time the Compose tree is shown, so the dropdown's BackHandler works.
        assertTrue(owner.onBackPressedDispatcher.hasEnabledCallbacks())

        owner.onBackPressedDispatcher.onBackPressed()
        assertEquals(1, pressed)
        owner.destroy()
    }

    @Test
    fun destroyLeavesNoEnabledCallbacks() {
        val owner = UrxrPresentationOwner()
        owner.resume()
        owner.onBackPressedDispatcher.addCallback(
            owner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = Unit
            },
        )
        assertTrue(owner.onBackPressedDispatcher.hasEnabledCallbacks())

        owner.destroy()
        assertFalse(owner.onBackPressedDispatcher.hasEnabledCallbacks())
    }
}
