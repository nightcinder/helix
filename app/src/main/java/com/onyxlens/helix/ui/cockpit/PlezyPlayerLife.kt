package com.onyxlens.helix.ui.cockpit

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.Collections
import java.util.WeakHashMap

/**
 * How long Plezy's players live. Taking the engine off the Activity ends them, so it stays on while a video page moves
 * between panels. Once no panel shows Plezy it [leave]s, and the video is over.
 */
internal class PlezyAttachment(
    private val shown: () -> Boolean,
    private val afterThisPass: (() -> Unit) -> Unit,
    private val leave: (Activity) -> Unit,
) {
    private var attachedTo: Activity? = null

    /** [attach] puts the engine on [activity]. It runs only when the engine is not on it yet. */
    fun join(activity: Activity, attach: () -> Unit) {
        if (attachedTo === activity) return
        attach()
        attachedTo = activity
    }

    /** A panel stopped showing Plezy. A move shows it again in the same pass of the screen; after a leave none does. */
    fun hidden() = afterThisPass {
        val activity = attachedTo
        if (activity != null && !shown()) {
            attachedTo = null
            leave(activity)
        }
    }
}

/**
 * Plezy's players take their video view out of the window's content view when they close, but in Helix the view sits
 * in the panel. It would stay there: black, over the next video, and counted as one. This stands in front of the two
 * video players and takes the view out once the last video is closed.
 */
internal class PlezyClosedVideos(private val videoViews: () -> List<View>) {
    /** The players that have a video, by channel, each with the id Plezy gave that video. */
    private val open = mutableMapOf<String, Long?>()
    private val closed: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())

    fun watch(channel: String, player: MethodChannel.MethodCallHandler) =
        MethodChannel.MethodCallHandler { call, result ->
            when (call.method) {
                "initialize" -> {
                    open[channel] = call.videoId()
                    player.onMethodCall(call, result)
                }
                "dispose" -> player.onMethodCall(call, closing(channel, call.videoId(), result))
                else -> player.onMethodCall(call, result)
            }
        }

    /** Takes closed views out of [root], for one that was between two panels when its player closed. */
    fun purge(root: ViewGroup) = closed.toList().forEach(root::removeView)

    /** Every player ended with the Activity. */
    fun forget() = open.clear()

    private fun closing(channel: String, id: Long?, result: MethodChannel.Result): MethodChannel.Result {
        // Plezy's player ignores the close of a video that a newer one has replaced.
        val replaced = id != null && open[channel] != null && open[channel] != id
        if (!replaced) open.remove(channel)
        if (replaced || open.isNotEmpty()) return result
        // Listed now: the view of a video that starts while this one is closing is not among them.
        val leftOver = videoViews()
        return object : MethodChannel.Result by result {
            // Not before the player answers: it draws into the view until then.
            override fun success(value: Any?) {
                closed.addAll(leftOver)
                leftOver.forEach { (it.parent as? ViewGroup)?.removeView(it) }
                result.success(value)
            }
        }
    }

    private fun MethodCall.videoId(): Long? = argument<Number>("instanceId")?.toLong()
}
