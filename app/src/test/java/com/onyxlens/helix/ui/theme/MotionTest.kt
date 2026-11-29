package com.onyxlens.helix.ui.theme

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTest {
    @Test
    fun `animator scale zero means reduced motion`() {
        assertTrue(isReducedMotion(0f))
    }

    @Test
    fun `any non-zero animator scale keeps motion on`() {
        assertFalse(isReducedMotion(1f))
        assertFalse(isReducedMotion(0.5f))
        assertFalse(isReducedMotion(10f))
    }

    @Test
    fun `pressed control scales to the press token`() {
        assertEquals(HelixMotion.PRESS_SCALE, pressScaleTarget(pressed = true, reducedMotion = false), 0f)
        assertEquals(1f, pressScaleTarget(pressed = false, reducedMotion = false), 0f)
    }

    @Test
    fun `reduced motion never scales a pressed control`() {
        assertEquals(1f, pressScaleTarget(pressed = true, reducedMotion = true), 0f)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `reduced motion follows the animator scale while collected`() = runTest(UnconfinedTestDispatcher()) {
        var scale = 1f
        var notify: (() -> Unit)? = null
        val seen = mutableListOf<Boolean>()
        val job = launch {
            reducedMotionUpdates(read = { scale }) { callback ->
                notify = callback
                val unregister: () -> Unit = { notify = null }
                unregister
            }.toList(seen)
        }
        assertEquals(listOf(false), seen)

        scale = 0f
        notify!!.invoke()
        assertEquals(listOf(false, true), seen)

        scale = 1f
        notify!!.invoke()
        assertEquals(listOf(false, true, false), seen)
        job.cancelAndJoin()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `an unchanged scale does not emit again`() = runTest(UnconfinedTestDispatcher()) {
        var scale = 0f
        var notify: (() -> Unit)? = null
        val seen = mutableListOf<Boolean>()
        val job = launch {
            reducedMotionUpdates(read = { scale }) { callback ->
                notify = callback
                val unregister: () -> Unit = { notify = null }
                unregister
            }.toList(seen)
        }
        assertEquals(listOf(true), seen)

        // Another animation setting changed, the animator scale did not: no duplicate emission.
        notify!!.invoke()
        // 0.5 and 1 are both "motion on", so only the first move out of 0 emits.
        scale = 0.5f
        notify!!.invoke()
        scale = 1f
        notify!!.invoke()
        assertEquals(listOf(true, false), seen)
        job.cancelAndJoin()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `the settings observer is released when collection stops`() = runTest(UnconfinedTestDispatcher()) {
        var registered = false
        val job = launch {
            reducedMotionUpdates(read = { 1f }) {
                registered = true
                val unregister: () -> Unit = { registered = false }
                unregister
            }.toList(mutableListOf())
        }
        assertTrue(registered)
        job.cancelAndJoin()
        assertFalse(registered)
    }
}
