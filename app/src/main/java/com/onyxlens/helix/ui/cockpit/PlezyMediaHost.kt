package com.onyxlens.helix.ui.cockpit

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.edde746.plezy.exoplayer.ExoPlayerPlugin
import com.edde746.plezy.mpv.MpvPlayerPlugin
import com.edde746.plezy.shared.PlezyEmbedding
import com.onyxlens.helix.R
import io.flutter.embedding.android.ExclusiveAppComponent
import io.flutter.embedding.android.FlutterTextureView
import io.flutter.embedding.android.FlutterView
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.FlutterEngineCache
import io.flutter.embedding.engine.dart.DartExecutor
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.platform.PlatformPlugin

/**
 * Embeds Plezy (GPL-3.0, https://github.com/edde746/plezy) through Flutter add-to-app. The Flutter module lives in
 * `media-plezy/`; its AARs (Dart code + pub plugins) come from `flutter build aar` and Plezy's native player code
 * from the `:plezy_native` library module.
 *
 * One FlutterEngine is created lazily and cached for the whole process, so sign-in state and playback survive the slot
 * moving between the compact, centre and swap placements. A FlutterView can attach to one engine at a time, so each
 * placement change attaches a fresh view to the same engine. [PlezyAttachment] ends the players when the slot is left.
 *
 * Ownership: attaching happens in a DisposableEffect (never during composition) and claims a token from
 * [PlezyEngine.ownership]. When a new placement attaches it first hands off from the previous one (detaching its view
 * and moving the video container into the new root); the old placement's later `release()` then sees a stale token and
 * does nothing, so it cannot undo the new placement's attachment.
 */
@Stable
class PlezyMediaHost(
    private val activity: Activity,
    private val lifecycle: Lifecycle,
    private val onVideoStarted: () -> Unit = {},
) : EmbeddedMediaHost {
    override val id: String = "plezy"

    override val providesOwnVideoSurface: Boolean = true

    @Composable
    override fun isAvailable(): Boolean = true

    @Composable
    override fun hasVideo(): Boolean = PlezyEngine.videoActive

    override fun pauseVideo() {
        val plugins = FlutterEngineCache.getInstance().get(PlezyEngine.ENGINE_ID)?.plugins ?: return
        pausePlezyPlayers(
            exo = plugins.get(ExoPlayerPlugin::class.java) as? ExoPlayerPlugin,
            mpv = plugins.get(MpvPlayerPlugin::class.java) as? MpvPlayerPlugin,
        )
    }

    @Composable
    override fun Content(state: EmbeddedMediaState, modifier: Modifier) {
        val holder = remember { PlezyViewHolder(activity, lifecycle, onVideoStarted) }
        DisposableEffect(holder) {
            holder.attach()
            onDispose { holder.release() }
        }
        AndroidView(
            factory = { holder.root },
            modifier = modifier.onFocusChanged { holder.setFocused(it.hasFocus) },
        )
    }
}

/** Process-wide cached FlutterEngine for Plezy plus the "video is up" flag the cockpit slot reads. */
object PlezyEngine {
    internal const val ENGINE_ID = "plezy"

    var videoActive by mutableStateOf(false)
        internal set

    internal val ownership = PlezyOwnership()

    /** The placement that currently owns the engine; null when no Plezy slot is on screen. */
    internal var currentHolder: PlezyViewHolder? = null

    private val closedVideos = PlezyClosedVideos { currentHolder?.videoContainers().orEmpty() }

    internal val attachment = PlezyAttachment(
        shown = { currentHolder != null },
        afterThisPass = { Handler(Looper.getMainLooper()).post(it) },
        leave = ::endPlayers,
    )

    internal fun purgeClosedVideos(root: ViewGroup) = closedVideos.purge(root)

    private fun endPlayers(activity: Activity) {
        FlutterEngineCache.getInstance().get(ENGINE_ID)?.activityControlSurface?.detachFromActivityForConfigChanges()
        closedVideos.forget()
        // The video views parked for a next panel belong to players that are gone now.
        PlezyEmbedding.adoptParkedVideo(FrameLayout(activity))
    }

    private fun watchClosedVideos(engine: FlutterEngine) {
        val players = listOf<Pair<String, Class<out FlutterPlugin>>>(
            "com.plezy/exo_player" to ExoPlayerPlugin::class.java,
            "com.plezy/mpv_player" to MpvPlayerPlugin::class.java,
        )
        for ((channel, type) in players) {
            val player = engine.plugins.get(type) as? MethodChannel.MethodCallHandler ?: continue
            MethodChannel(engine.dartExecutor.binaryMessenger, channel)
                .setMethodCallHandler(closedVideos.watch(channel, player))
        }
    }

    fun get(context: Context): FlutterEngine {
        val cache = FlutterEngineCache.getInstance()
        cache.get(ENGINE_ID)?.let { return it }
        val app = context.applicationContext
        // automaticallyRegisterPlugins = true: the generated registrant wires every pub plugin from the module AAR.
        val engine = FlutterEngine(app, null, true)
        PlezyEmbedding.configureEngine(engine, app)
        watchClosedVideos(engine)
        engine.dartExecutor.executeDartEntrypoint(DartExecutor.DartEntrypoint.createDefault())
        cache.put(ENGINE_ID, engine)
        return engine
    }

    /** The engine, only while a Plezy slot owns it (so non-Plezy hosts never touch it). */
    internal fun activeEngine(): FlutterEngine? =
        if (currentHolder != null) FlutterEngineCache.getInstance().get(ENGINE_ID) else null
}

/**
 * Pauses the video in Plezy's two players, with the calls Plezy's own screen makes. Plezy then shows the pause and does
 * not start again by itself. A player without a video has nothing to do.
 */
internal fun pausePlezyPlayers(exo: MethodChannel.MethodCallHandler?, mpv: MethodChannel.MethodCallHandler?) {
    exo?.onMethodCall(MethodCall("pause", null), PauseAnswer)
    mpv?.onMethodCall(MethodCall("setProperty", mapOf("name" to "pause", "value" to "yes")), PauseAnswer)
}

private object PauseAnswer : MethodChannel.Result {
    override fun success(result: Any?) = Unit

    // Also the answer of a player that has no video.
    override fun error(errorCode: String, errorMessage: String?, errorDetails: Any?) {
        Log.d("PlezyMediaHost", "pause: $errorCode $errorMessage")
    }

    override fun notImplemented() {
        Log.w("PlezyMediaHost", "Plezy's player does not know how to pause")
    }
}

/**
 * Forwards Activity callbacks to the Plezy engine. Safe to call from any host Activity: it does nothing unless a Plezy
 * slot currently owns the engine.
 */
object PlezyHostBridge {
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean =
        PlezyEngine.activeEngine()?.activityControlSurface?.onActivityResult(requestCode, resultCode, data) ?: false

    fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray): Boolean =
        PlezyEngine.activeEngine()?.activityControlSurface
            ?.onRequestPermissionsResult(requestCode, permissions, grantResults) ?: false

    fun onNewIntent(intent: Intent) {
        PlezyEngine.activeEngine()?.activityControlSurface?.onNewIntent(intent)
    }

    fun onUserLeaveHint() {
        PlezyEngine.activeEngine()?.activityControlSurface?.onUserLeaveHint()
    }

    fun onSaveInstanceState(outState: Bundle) {
        PlezyEngine.activeEngine()?.activityControlSurface?.onSaveInstanceState(outState)
    }
}

/** Owns the FlutterView and the FrameLayout it shares with Plezy's video SurfaceViews, for one placement. */
internal class PlezyViewHolder(
    private val activity: Activity,
    private val lifecycle: Lifecycle,
    onVideoStarted: () -> Unit,
) {
    private var token = 0L
    private var engine: FlutterEngine? = null
    private var platformPlugin: PlatformPlugin? = null
    private var focused = false

    // Back goes to Plezy's navigator only while the slot has focus. When Flutter has nothing left to pop it calls
    // SystemNavigator.pop, which lands in popSystemNavigator() below and re-dispatches to Helix with this disabled.
    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = popRoute()
    }

    private val platformDelegate = object : PlatformPlugin.PlatformPluginDelegate {
        override fun popSystemNavigator(): Boolean {
            val dispatcher = (activity as? ComponentActivity)?.onBackPressedDispatcher ?: return false
            backCallback.isEnabled = false
            try {
                dispatcher.onBackPressed()
            } finally {
                backCallback.isEnabled = focused && PlezyEngine.ownership.isOwner(token)
            }
            return true
        }
    }

    fun setFocused(value: Boolean) {
        focused = value
        backCallback.isEnabled = value && PlezyEngine.ownership.isOwner(token)
    }

    private val flutterView = FlutterView(activity, FlutterTextureView(activity)).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
    }

    private val videoViews = PlezyVideoViews(flutterView, { PlezyEngine.ownership.isOwner(token) }, onVideoStarted)

    val root: FrameLayout = FrameLayout(activity).apply {
        setTag(R.id.urxr_capture_surface_name, R.string.urxr_capture_plezy_layer)
        addView(flutterView)
        setOnHierarchyChangeListener(videoViews)
    }

    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        if (!PlezyEngine.ownership.isOwner(token)) return@LifecycleEventObserver
        val channel = engine?.lifecycleChannel ?: return@LifecycleEventObserver
        when (event) {
            Lifecycle.Event.ON_RESUME -> channel.appIsResumed()
            Lifecycle.Event.ON_PAUSE -> channel.appIsInactive()
            Lifecycle.Event.ON_STOP -> channel.appIsPaused()
            Lifecycle.Event.ON_DESTROY -> channel.appIsDetached()
            else -> Unit
        }
    }

    /** Called from a DisposableEffect (apply phase), never during composition. */
    fun attach() {
        val eng = PlezyEngine.get(activity)
        engine = eng
        token = PlezyEngine.ownership.claim()
        val previous = PlezyEngine.currentHolder
        PlezyEngine.currentHolder = this
        videoViews.moving = true
        previous?.takeIf { it !== this }?.handOffTo(this)

        PlezyEmbedding.surfaceRoot = root
        PlezyEmbedding.adoptParkedVideo(root)
        PlezyEngine.purgeClosedVideos(root)
        videoViews.moving = false
        (activity as? ComponentActivity)?.onBackPressedDispatcher?.addCallback(backCallback)
        backCallback.isEnabled = focused
        flutterView.attachToFlutterEngine(eng)
        // Attaching again would end the players, so a move leaves the engine on the Activity.
        PlezyEngine.attachment.join(activity) {
            eng.activityControlSurface.attachToActivity(PlezyComponent(activity), lifecycle)
        }
        platformPlugin = PlatformPlugin(activity, eng.platformChannel, platformDelegate)
        // Adding the observer replays the current lifecycle state, so a resumed host sends appIsResumed() here.
        lifecycle.addObserver(lifecycleObserver)
        videoViews.sync(root)
    }

    /** The new owner has claimed; tear down this placement's view and move the video container across. */
    private fun handOffTo(next: PlezyViewHolder) {
        detachView()
        PlezyEmbedding.reparentVideo(root, next.root)
    }

    private fun detachView() {
        lifecycle.removeObserver(lifecycleObserver)
        backCallback.remove()
        platformPlugin?.destroy()
        platformPlugin = null
        if (flutterView.isAttachedToFlutterEngine) flutterView.detachFromFlutterEngine()
    }

    fun popRoute() {
        if (PlezyEngine.ownership.isOwner(token)) engine?.navigationChannel?.popRoute()
    }

    fun release() {
        // A stale holder was already torn down by the new owner's hand-off; touching the engine now would undo it.
        if (!PlezyEngine.ownership.release(token)) return
        if (PlezyEngine.currentHolder === this) PlezyEngine.currentHolder = null
        if (PlezyEmbedding.surfaceRoot === root) PlezyEmbedding.surfaceRoot = null
        PlezyEngine.videoActive = false
        // Compose disposes the old placement before the new one attaches, so park the video container for adoption.
        PlezyEmbedding.parkVideo(root)
        engine?.lifecycleChannel?.appIsInactive()
        detachView()
        PlezyEngine.attachment.hidden()
    }

    fun videoContainers(): List<View> = (0 until root.childCount).map(root::getChildAt).filter { it !== flutterView }
}

private class PlezyComponent(private val activity: Activity) : ExclusiveAppComponent<Activity> {
    override fun detachFromFlutterEngine() = Unit
    override fun getAppComponent(): Activity = activity
}

/**
 * Watches the views beside the FlutterView: Plezy adds its video container while a video is on screen. A container that
 * Plezy adds is a video that starts. One that Helix brings along from the last placement ([moving]) is not.
 */
internal class PlezyVideoViews(
    private val flutterView: View,
    private val isOwner: () -> Boolean,
    private val onStarted: () -> Unit,
) : ViewGroup.OnHierarchyChangeListener {
    var moving = false

    override fun onChildViewAdded(parent: View?, child: View?) {
        if (child === flutterView || !isOwner()) return
        sync(parent as ViewGroup)
        if (!moving) onStarted()
    }

    override fun onChildViewRemoved(parent: View?, child: View?) {
        if (child !== flutterView) sync(parent as ViewGroup)
    }

    /** Only the owning placement drives the flag; a stale root's child changes must not clobber it. */
    fun sync(root: ViewGroup) {
        if (!isOwner()) return
        PlezyEngine.videoActive = root.childCount > 1
    }
}
