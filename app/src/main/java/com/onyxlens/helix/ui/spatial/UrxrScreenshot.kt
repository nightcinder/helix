package com.onyxlens.helix.ui.spatial

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.core.graphics.createBitmap
import com.onyxlens.helix.R
import java.io.IOException
import java.time.Instant
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalUrxrScreenshot = staticCompositionLocalOf<UrxrScreenshotController?> { null }

private const val PNG_QUALITY = 100

/** Owned by the phone activity. The Presentation host supplies the only eligible window. */
internal class UrxrScreenshotController(private val context: Context, private val scope: CoroutineScope) {
    var presentation by mutableStateOf<UrxrCockpitPresentation?>(null)
    var inProgress by mutableStateOf(false)
        internal set

    val isAvailable: Boolean get() = captureWindow() != null

    fun capture() {
        if (inProgress) return
        val window = captureWindow()
        if (window == null) {
            toast(context.getString(R.string.urxr_capture_no_display))
            return
        }
        val capturedAt = Instant.now()
        inProgress = true
        scope.launch {
            try {
                val missing = captureScreenshot(context, window, capturedAt)
                toast(
                    if (missing.isEmpty()) context.getString(R.string.urxr_capture_saved)
                    else context.getString(R.string.urxr_capture_partial, missing.joinToString()),
                )
            } catch (error: ScreenshotWindowException) {
                toast(context.getString(error.messageRes))
            } catch (error: CancellationException) {
                throw error
            } catch (_: IOException) {
                toast(context.getString(R.string.urxr_capture_save_failed))
            } catch (_: SecurityException) {
                toast(context.getString(R.string.urxr_capture_save_failed))
            } catch (_: IllegalArgumentException) {
                toast(context.getString(R.string.urxr_capture_save_failed))
            } catch (_: IllegalStateException) {
                toast(context.getString(R.string.urxr_capture_save_failed))
            } finally {
                inProgress = false
            }
        }
    }

    private fun captureWindow(): Window? {
        val current = presentation ?: return null
        val display = current.display
        return current.window.takeIf { canCaptureGlasses(display.displayId, current.isShowing, display.isValid) }
    }

    private fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

private class ScreenshotWindowException(@StringRes val messageRes: Int) : IOException()

private data class ScreenshotSurface(
    val view: SurfaceView,
    val size: IntSize,
    val placement: ScreenshotSurfacePlacement,
    val order: Int,
    @StringRes val nameRes: Int,
)

private class ScreenshotSurfaceCopy(val surface: ScreenshotSurface, val name: String) {
    val bitmap = createBitmap(surface.size.width, surface.size.height, Bitmap.Config.ARGB_8888)
}

private suspend fun captureScreenshot(context: Context, window: Window, capturedAt: Instant): List<String> {
    if (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) {
        throw ScreenshotWindowException(R.string.urxr_capture_secure_window)
    }
    val decor = window.decorView
    val size = IntSize(decor.width, decor.height)
    if (!decor.isAttachedToWindow || size.width <= 0 || size.height <= 0) {
        throw ScreenshotWindowException(R.string.urxr_capture_window_not_ready)
    }
    val surfaces = decor.screenshotSurfaces(size).sortedBy { it.order }.toList()
    val nameCounts = surfaces.groupingBy { it.nameRes }.eachCount()
    val windowBitmap = createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
    val copies = mutableListOf<ScreenshotSurfaceCopy>()
    try {
        surfaces.forEachIndexed { index, surface ->
            val name = context.getString(surface.nameRes)
            val label = if (nameCounts.getValue(surface.nameRes) > 1) {
                context.getString(R.string.urxr_capture_numbered_layer, name, index + 1)
            } else {
                name
            }
            copies += ScreenshotSurfaceCopy(surface, label)
        }
        val codes = copyScreenshotFrame(window, windowBitmap, copies)
        return withContext(Dispatchers.IO) {
            val blankLayers = compositeScreenshot(windowBitmap, copies, codes)
            saveScreenshot(context.contentResolver, windowBitmap, screenshotFileName(capturedAt))
            blankLayers
        }
    } finally {
        windowBitmap.recycle()
        copies.forEach { it.bitmap.recycle() }
    }
}

private fun View.screenshotSurfaces(
    windowSize: IntSize,
    @StringRes inheritedName: Int = R.string.urxr_capture_video_layer,
): Sequence<ScreenshotSurface> = sequence {
    if (!isShown || alpha <= 0f) return@sequence
    val name = getTag(R.id.urxr_capture_surface_name) as? Int ?: inheritedName
    when (this@screenshotSurfaces) {
        is SurfaceView -> {
            val visible = Rect()
            val origin = Point()
            if (!getGlobalVisibleRect(visible, origin)) return@sequence
            val size = IntSize(width, height)
            val placement = screenshotSurfacePlacement(
                IntOffset(origin.x, origin.y), size, visible.toIntRect(), windowSize,
            ) ?: return@sequence
            // The video and subtitle surfaces on older devices are below the window, in view-tree order.
            val order = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) compositionOrder else -1
            yield(ScreenshotSurface(this@screenshotSurfaces, size, placement, order, name))
        }
        is ViewGroup -> repeat(childCount) { yieldAll(getChildAt(it).screenshotSurfaces(windowSize, name)) }
    }
}

private suspend fun copyScreenshotFrame(
    window: Window,
    windowBitmap: Bitmap,
    surfaces: List<ScreenshotSurfaceCopy>,
): List<Int> = coroutineScope {
    val handler = Handler(Looper.getMainLooper())
    // Issue every request in the same main-thread turn to keep the copied frames close together.
    val windowCopy = async(start = CoroutineStart.UNDISPATCHED) {
        awaitPixelCopy { PixelCopy.request(window, windowBitmap, it, handler) }
    }
    val surfaceCopies = surfaces.map { copy ->
        async(start = CoroutineStart.UNDISPATCHED) {
            awaitPixelCopy { PixelCopy.request(copy.surface.view, copy.bitmap, it, handler) }
        }
    }
    when (windowCopy.await()) {
        PixelCopy.SUCCESS -> surfaceCopies.awaitAll()
        PixelCopy.ERROR_SOURCE_NO_DATA -> throw ScreenshotWindowException(R.string.urxr_capture_window_not_ready)
        PixelCopy.ERROR_TIMEOUT -> throw ScreenshotWindowException(R.string.urxr_capture_window_timeout)
        else -> throw ScreenshotWindowException(R.string.urxr_capture_window_failed)
    }
}

// PixelCopy owns the destination until it calls back, even if the activity's scope is cancelled.
private suspend fun awaitPixelCopy(request: (PixelCopy.OnPixelCopyFinishedListener) -> Unit): Int =
    suspendCoroutine { continuation ->
        try {
            request { continuation.resume(it) }
        } catch (_: IllegalArgumentException) {
            continuation.resume(PixelCopy.ERROR_SOURCE_INVALID)
        } catch (_: SecurityException) {
            continuation.resume(PixelCopy.ERROR_SOURCE_INVALID)
        }
    }

private fun compositeScreenshot(
    windowBitmap: Bitmap,
    copies: List<ScreenshotSurfaceCopy>,
    codes: List<Int>,
): List<String> {
    val results = copies.zip(codes) { copy, code ->
        val succeeded = code == PixelCopy.SUCCESS
        ScreenshotSurfaceResult(copy.name, succeeded, succeeded && copy.bitmap.isBlack(copy.surface.placement.source))
    }
    val (behind, above) = copies.zip(results).filterNot { it.second.isBlank }.partition { it.first.surface.order < 0 }
    val canvas = Canvas(windowBitmap)
    val paint = Paint().apply { blendMode = BlendMode.DST_OVER }
    // Fill the window's transparent holes without covering the cursor or player controls.
    behind.asReversed().forEach { (copy, _) -> canvas.drawScreenshotSurface(copy, paint) }
    paint.blendMode = BlendMode.SRC_OVER
    above.forEach { (copy, _) -> canvas.drawScreenshotSurface(copy, paint) }
    canvas.drawColor(Color.BLACK, BlendMode.DST_OVER)
    return blankScreenshotLayers(results)
}

private fun Canvas.drawScreenshotSurface(copy: ScreenshotSurfaceCopy, paint: Paint) {
    val (source, destination) = copy.surface.placement
    drawBitmap(copy.bitmap, source.toAndroidRect(), destination.toAndroidRect(), paint)
}

private fun Bitmap.isBlack(visible: IntRect): Boolean {
    val row = IntArray(visible.width)
    return (visible.top until visible.bottom).all { y ->
        getPixels(row, 0, row.size, visible.left, y, row.size, 1)
        row.all { it == Color.BLACK }
    }
}

private fun Rect.toIntRect() = IntRect(left, top, right, bottom)
private fun IntRect.toAndroidRect() = Rect(left, top, right, bottom)

private fun saveScreenshot(resolver: ContentResolver, bitmap: Bitmap, name: String) {
    val images = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val pending = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Helix/")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(images, pending) ?: throw IOException("MediaStore did not create an image")
    var published = false
    try {
        val written = resolver.openOutputStream(uri)?.use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, output)
        }
        val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        published = written == true && resolver.update(uri, ready, null, null) == 1
        if (!published) throw IOException("MediaStore did not publish the PNG")
    } finally {
        if (!published) runCatching { resolver.delete(uri, null, null) }
    }
}
