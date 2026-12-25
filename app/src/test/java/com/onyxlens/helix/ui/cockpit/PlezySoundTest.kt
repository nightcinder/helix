package com.onyxlens.helix.ui.cockpit

import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import android.os.Looper
import android.view.View
import com.edde746.plezy.exoplayer.ExoPlayerPlugin
import com.edde746.plezy.mpv.MpvPlayerPlugin
import io.flutter.embedding.engine.FlutterEngineCache
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlezySoundTest {
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private val flutter = View(activity)
    private val root = FrameLayout(activity).apply { addView(flutter) }
    private var owner = true
    private var starts = 0
    private val views = PlezyVideoViews(flutter, { owner }, { starts++ }).also(root::setOnHierarchyChangeListener)

    @After
    fun forget() {
        PlezyEngine.videoActive = false
    }

    @Test
    fun aVideoThatPlezyAdds_isAStart_alsoWhenAnOldContainerStillLies() {
        root.addView(View(activity), 0)
        assertEquals(1, starts)
        assertTrue(PlezyEngine.videoActive)
        root.addView(View(activity), 0)
        assertEquals(2, starts)
    }

    @Test
    fun aVideoThatHelixBringsAlong_isNoStart() {
        views.moving = true
        root.addView(View(activity), 0)
        views.moving = false
        views.sync(root)
        assertEquals(0, starts)
        assertTrue(PlezyEngine.videoActive)
    }

    @Test
    fun theFlutterViewTakenOutAndPutBack_isNoStart() {
        root.removeView(flutter)
        root.addView(flutter)
        assertEquals(0, starts)
    }

    @Test
    fun aPlacementThatNoLongerOwnsThePlayer_changesNothing() {
        owner = false
        root.addView(View(activity), 0)
        assertEquals(0, starts)
        assertFalse(PlezyEngine.videoActive)
    }

    private class Answer : MethodChannel.Result {
        val given = mutableListOf<String>()

        override fun success(result: Any?) {
            given += "success"
        }

        override fun error(errorCode: String, errorMessage: String?, errorDetails: Any?) {
            given += "error"
        }

        override fun notImplemented() {
            given += "notImplemented"
        }
    }

    private fun recorder(calls: MutableList<MethodCall>) = MethodChannel.MethodCallHandler { call, result ->
        calls += call
        result.success(null)
    }

    @Test
    fun stoppingAVideo_pausesBothPlayers_asPlezyItselfDoes() {
        val exo = mutableListOf<MethodCall>()
        val mpv = mutableListOf<MethodCall>()
        pausePlezyPlayers(recorder(exo), recorder(mpv))
        assertEquals(listOf("pause"), exo.map { it.method })
        assertEquals("setProperty", mpv.single().method)
        assertEquals("pause", mpv.single().argument<String>("name"))
        assertEquals("yes", mpv.single().argument<String>("value"))
    }

    // Against Plezy's own classes: they know the calls, and one without a video answers and does nothing.
    @Test
    fun plezysPlayersWithoutAVideo_takeTheCalls() {
        val exo = Answer()
        val mpv = Answer()
        ExoPlayerPlugin().onMethodCall(MethodCall("pause", null), exo)
        MpvPlayerPlugin().onMethodCall(MethodCall("setProperty", mapOf("name" to "pause", "value" to "yes")), mpv)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("success"), exo.given)
        assertEquals(1, mpv.given.size)
        assertFalse("notImplemented" in mpv.given)
    }

    @Test
    fun beforePlezyHasRun_thereIsNothingToStop() {
        PlezyMediaHost(activity, activity.lifecycle).pauseVideo()
        assertNull(FlutterEngineCache.getInstance().get(PlezyEngine.ENGINE_ID))
    }
}
