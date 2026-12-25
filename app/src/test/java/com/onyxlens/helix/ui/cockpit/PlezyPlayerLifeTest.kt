package com.onyxlens.helix.ui.cockpit

import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import com.edde746.plezy.exoplayer.ExoPlayerPlugin
import com.edde746.plezy.mpv.MpvPlayerPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlezyPlayerLifeTest {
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
    private val root = FrameLayout(activity)
    private val closedVideos = PlezyClosedVideos { (0 until root.childCount).map(root::getChildAt) }
    private val exo = closedVideos.watch("exo", ExoPlayerPlugin())
    private val mpv = closedVideos.watch("mpv", MpvPlayerPlugin())

    private object Ignore : MethodChannel.Result {
        override fun success(result: Any?) = Unit
        override fun error(errorCode: String, errorMessage: String?, errorDetails: Any?) = Unit
        override fun notImplemented() = Unit
    }

    private fun MethodChannel.MethodCallHandler.call(method: String, id: Int, result: MethodChannel.Result = Ignore) =
        onMethodCall(MethodCall(method, mapOf("instanceId" to id)), result)

    private fun video() = View(activity).also { root.addView(it, 0) }

    @Test
    fun aClosedVideo_leavesNoViewInThePanel() {
        for (player in listOf(exo, mpv)) {
            player.call("initialize", 1)
            video()
            player.call("dispose", 1)
            assertEquals(0, root.childCount)
        }
    }

    @Test
    fun theLateCloseOfAReplacedVideo_leavesTheNewOne() {
        exo.call("initialize", 1)
        exo.call("initialize", 2)
        video()
        exo.call("dispose", 1)
        assertEquals(1, root.childCount)
        exo.call("dispose", 2)
        assertEquals(0, root.childCount)
    }

    @Test
    fun whileTheOtherPlayerHasAVideo_nothingIsTakenOut() {
        exo.call("initialize", 1)
        mpv.call("initialize", 2)
        video()
        exo.call("dispose", 1)
        assertEquals(1, root.childCount)
        mpv.call("dispose", 2)
        assertEquals(0, root.childCount)
    }

    @Test
    fun theViewGoesWhenThePlayerAnswers_andAVideoStartedMeanwhileStays() {
        var answer: MethodChannel.Result? = null
        val slow = closedVideos.watch("slow") { _, result -> answer = result }
        video()
        slow.call("dispose", 1)
        val next = video()
        assertEquals(2, root.childCount)
        answer?.success(null)
        assertEquals(listOf(next), (0 until root.childCount).map(root::getChildAt))
    }

    @Test
    fun aViewThatWasBetweenTwoPanels_isTakenOutOfTheNextOne() {
        var answer: MethodChannel.Result? = null
        val slow = closedVideos.watch("slow") { _, result -> answer = result }
        val view = video()
        slow.call("dispose", 1)
        root.removeView(view)
        answer?.success(null)
        val next = FrameLayout(activity).apply { addView(view) }
        closedVideos.purge(next)
        assertNull(view.parent)
    }

    @Test
    fun otherCalls_goToThePlayerAsTheyCome() {
        val calls = mutableListOf<String>()
        val player = closedVideos.watch("other") { call, _ -> calls += call.method }
        video()
        player.onMethodCall(MethodCall("getHeapSize", null), Ignore)
        assertEquals(listOf("getHeapSize"), calls)
        assertEquals(1, root.childCount)
    }
}
