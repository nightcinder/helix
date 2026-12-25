package com.edde746.plezy.shared

import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.Process
import android.view.ViewGroup
import com.edde746.mpv.MediaCodecQuery
import com.edde746.plezy.UserCertificateChannel
import com.edde746.plezy.deeplink.DeepLinkPlugin
import com.edde746.plezy.exoplayer.ExoPlayerPlugin
import com.edde746.plezy.mpv.MpvAudioPlayerPlugin
import com.edde746.plezy.mpv.MpvPlayerPlugin
import com.edde746.plezy.watchnext.WatchNextPlugin
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

/**
 * Helix add-to-app hook (not upstream Plezy code, which is GPL-3.0 like the rest of this module).
 *
 * Upstream does this work inside PlezyActivity (a FlutterActivity). Embedded in Helix there is no PlezyActivity, so
 * [configureEngine] registers the same custom plugins and the small set of platform channels the Dart side calls,
 * and [surfaceRoot] tells [PlayerSurfaceHost] which view group holds the FlutterView so video SurfaceViews are
 * attached inside the Helix panel instead of the window's content view.
 */
object PlezyEmbedding {
  /** Set by the host to the view group that contains the FlutterView (the video container goes beneath it). */
  @JvmStatic
  @Volatile
  var surfaceRoot: ViewGroup? = null

  /**
   * Moves the mpv/Exo video container (everything in [from] except the FlutterView, which is last) into [to] and
   * re-applies the Flutter overlay ordering, so in-panel video follows a placement change.
   */
  @JvmStatic
  fun reparentVideo(from: ViewGroup, to: ViewGroup) {
    if (from === to) return
    val moved = (0 until from.childCount).map { from.getChildAt(it) }.filter { it.javaClass.name != FLUTTER_VIEW }
    for (child in moved) {
      from.removeView(child)
      to.addView(child, 0)
      if (child is ViewGroup) PlayerSurfaceHost.ensureFlutterOverlayOnTop(to, child)
    }
  }

  private val parkedVideo = mutableListOf<android.view.View>()

  /** Detaches the video container from a released root and keeps it until the next placement adopts it. */
  @JvmStatic
  fun parkVideo(from: ViewGroup) {
    val moved = (0 until from.childCount).map { from.getChildAt(it) }.filter { it.javaClass.name != FLUTTER_VIEW }
    for (child in moved) {
      from.removeView(child)
      parkedVideo.add(child)
    }
  }

  @JvmStatic
  fun adoptParkedVideo(to: ViewGroup) {
    val parked = parkedVideo.toList()
    parkedVideo.clear()
    for (child in parked) {
      (child.parent as? ViewGroup)?.removeView(child)
      to.addView(child, 0)
      if (child is ViewGroup) PlayerSurfaceHost.ensureFlutterOverlayOnTop(to, child)
    }
  }

  /** A player closed: takes its container out of the panel it is in now, or out of the ones that wait for a panel. */
  @JvmStatic
  fun removeVideo(container: android.view.View?) {
    parkedVideo.remove(container)
    (container?.parent as? ViewGroup)?.removeView(container)
  }

  private const val FLUTTER_VIEW = "io.flutter.embedding.android.FlutterView"

  @JvmStatic
  fun configureEngine(engine: FlutterEngine, app: Context) {
    engine.plugins.add(MpvPlayerPlugin())
    engine.plugins.add(ExoPlayerPlugin())
    engine.plugins.add(MpvAudioPlayerPlugin())
    engine.plugins.add(WatchNextPlugin())
    engine.plugins.add(DeepLinkPlugin())
    UserCertificateChannel().attach(engine.dartExecutor.binaryMessenger)

    val messenger = engine.dartExecutor.binaryMessenger

    MethodChannel(messenger, "com.plezy/device").setMethodCallHandler { call, result ->
      when (call.method) {
        "getTvDetection" -> result.success(tvDetection(app))
        "getDeviceName" -> result.success(Build.MODEL)
        "getPerformanceSignals" -> result.success(performanceSignals(app))
        "getVideoDecodeCapabilities" -> result.success(MediaCodecQuery.hardwareVideoDecodeSupport())
        "getPreviousExit" -> result.success(null)
        "setStartupPhase" -> result.success(false)
        "setRuntimeUiState" -> result.success(false)
        else -> result.notImplemented()
      }
    }
    MethodChannel(messenger, "com.plezy/theme").setMethodCallHandler { call, result ->
      when (call.method) {
        "getRenderer" -> result.success("texture")
        "setSplashTheme" -> result.success(true)
        else -> result.notImplemented()
      }
    }
    MethodChannel(messenger, "com.plezy/device_adjustment").setMethodCallHandler { call, result ->
      val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
      val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
      when (call.method) {
        "getMediaVolume" -> result.success(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toDouble() / max)
        "setMediaVolume" -> {
          val fraction = (call.arguments as? Number)?.toDouble()?.coerceIn(0.0, 1.0)
          if (fraction == null) {
            result.error("INVALID_ARGUMENT", "Expected a numeric value", null)
          } else {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(fraction * max).toInt(), 0)
            result.success(null)
          }
        }
        // Screen brightness belongs to the Helix window, not the embedded client.
        "getBrightness" -> result.success(0.5)
        "setBrightness", "restoreBrightness" -> result.success(null)
        else -> result.notImplemented()
      }
    }
    MethodChannel(messenger, "com.plezy/text_input").setMethodCallHandler { call, result ->
      if (call.method == "setNativeTextInputFocused") result.success(null) else result.notImplemented()
    }
    MethodChannel(messenger, "com.plezy/app_exit").setMethodCallHandler { call, result ->
      if (call.method == "requestExit") result.success(true) else result.notImplemented()
    }
    MethodChannel(messenger, "com.plezy/pip").setMethodCallHandler { call, result ->
      when (call.method) {
        "isSupported" -> result.success(false)
        "enter" -> result.success(mapOf("success" to false, "errorCode" to "not_supported"))
        "setAutoPipReady" -> result.success(true)
        else -> result.notImplemented()
      }
    }
    MethodChannel(messenger, "com.plezy/car_restrictions").setMethodCallHandler { call, result ->
      if (call.method == "getState") {
        result.success(mapOf("supported" to false, "pending" to false, "requiresDistractionOptimization" to false))
      } else {
        result.notImplemented()
      }
    }
  }

  private fun tvDetection(app: Context): Map<String, Any> {
    val pm = app.packageManager
    val uiModeType = app.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
    return mapOf(
      "isTv" to false,
      "isAutomotive" to false,
      "reasons" to emptyList<String>(),
      "isTelevisionUiMode" to (uiModeType == Configuration.UI_MODE_TYPE_TELEVISION),
      "hasTelevisionFeature" to false,
      "hasLeanback" to pm.hasSystemFeature("android.software.leanback"),
      "hasFireTvFeature" to false,
      "hasTouchscreen" to pm.hasSystemFeature("android.hardware.touchscreen"),
      "hasFakeTouch" to pm.hasSystemFeature("android.hardware.faketouch"),
      "manufacturer" to Build.MANUFACTURER,
      "model" to Build.MODEL,
    )
  }

  private fun performanceSignals(app: Context): Map<String, Any> {
    val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val info = ActivityManager.MemoryInfo()
    am.getMemoryInfo(info)
    return mapOf(
      "is64Bit" to Process.is64Bit(),
      "isLowRamDevice" to am.isLowRamDevice,
      "totalMemBytes" to info.totalMem,
    )
  }
}
