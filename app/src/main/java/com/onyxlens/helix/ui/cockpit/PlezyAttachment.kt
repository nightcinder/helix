package com.onyxlens.helix.ui.cockpit

import android.app.Activity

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
