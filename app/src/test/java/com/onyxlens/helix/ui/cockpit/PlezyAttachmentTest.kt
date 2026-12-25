package com.onyxlens.helix.ui.cockpit

import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import com.edde746.plezy.shared.PlezyEmbedding
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlezyAttachmentTest {
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

    // The attachment, with the screen's pass held back until the test ends it.
    private var shown = true
    private val pass = mutableListOf<() -> Unit>()
    private var attached = 0
    private var left = 0
    private val attachment = PlezyAttachment({ shown }, { pass += it }, { left++ })

    private fun join() = attachment.join(activity) { attached++ }

    private fun endPass() = pass.toList().also { pass.clear() }.forEach { it() }

    @Test
    fun aMove_leavesTheEngineOnTheActivity_soThePlayerLivesOn() {
        join()
        // The old panel goes and the new one comes, in one pass of the screen.
        shown = false
        attachment.hidden()
        shown = true
        join()
        endPass()
        assertEquals(1, attached)
        assertEquals(0, left)
    }

    @Test
    fun aPageThatNoPanelShows_endsThePlayers_andTheNextOneAttachesAgain() {
        join()
        shown = false
        attachment.hidden()
        assertEquals(0, left)
        endPass()
        assertEquals(1, left)
        attachment.hidden()
        endPass()
        assertEquals(1, left)
        join()
        assertEquals(2, attached)
    }

    @Test
    fun anotherActivity_isAttached() {
        join()
        val next = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        attachment.join(next) { attached++ }
        assertEquals(2, attached)
    }

    @Test
    fun anAttachThatFails_isTriedAgain() {
        runCatching { attachment.join(activity) { error("no engine") } }
        join()
        assertEquals(1, attached)
    }

    // The closed videos, against Plezy's own plugins: without an Activity they refuse to start and close as usual.

    @Test
    fun aClosedVideo_leavesThePanelItWasMovedTo() {
        val first = FrameLayout(activity)
        val next = FrameLayout(activity)
        val video = FrameLayout(activity)
        first.addView(video)
        PlezyEmbedding.reparentVideo(first, next)
        assertEquals(1, next.childCount)

        PlezyEmbedding.removeVideo(video)
        PlezyEmbedding.removeVideo(video)
        PlezyEmbedding.removeVideo(null)
        assertEquals(0, next.childCount)
    }

    @Test
    fun aVideoThatClosesBetweenTwoPanels_isNotBroughtToTheNextOne() {
        val first = FrameLayout(activity)
        val next = FrameLayout(activity)
        val video = FrameLayout(activity)
        first.addView(video)
        PlezyEmbedding.parkVideo(first)
        PlezyEmbedding.removeVideo(video)
        PlezyEmbedding.adoptParkedVideo(next)
        assertEquals(0, next.childCount)
    }
}
