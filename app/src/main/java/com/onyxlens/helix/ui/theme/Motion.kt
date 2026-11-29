package com.onyxlens.helix.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Motion tokens from DESIGN.md. Durations in ms; exits are faster than entrances. */
object HelixMotion {
    const val PRESS_IN_MS = 90
    const val FAST_MS = 150
    const val STANDARD_MS = 250
    const val EXIT_MS = 150
    const val EMPHASIZED_MS = 400

    /** Scale on press (DESIGN.md "press"): 96%, never lower. */
    const val PRESS_SCALE = 0.96f

    val StandardEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val ExitEasing = CubicBezierEasing(0.3f, 0f, 1f, 1f)
    val EmphasizedEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
}

/** Reduced motion is on when the system animator scale is exactly 0 ("Remove animations"). Pure, so it is unit tested. */
fun isReducedMotion(animatorDurationScale: Float): Boolean = animatorDurationScale == 0f

/** Target scale for a pressed control: reduced motion keeps the ripple colour step but never moves the control. */
fun pressScaleTarget(pressed: Boolean, reducedMotion: Boolean): Float =
    if (pressed && !reducedMotion) HelixMotion.PRESS_SCALE else 1f

/**
 * Reduced-motion state as a flow: the current value on collection, then again whenever the callback given to [observe] fires
 * and the value changed. [observe] registers the callback and returns the function that unregisters it, so the
 * Android settings observer is released when collection stops. Pure, so it is unit tested without a device.
 */
internal fun reducedMotionUpdates(
    read: () -> Float,
    observe: (notify: () -> Unit) -> () -> Unit,
): Flow<Boolean> = callbackFlow {
    trySend(isReducedMotion(read()))
    val unregister = observe { trySend(isReducedMotion(read())) }
    awaitClose { unregister() }
}.distinctUntilChanged()

/** Set once by [HelixTheme] so every control shares one settings observer; null outside the theme. */
internal val LocalReducedMotion = compositionLocalOf<Boolean?> { null }

/** Follows the system animator scale live: toggling "Remove animations" updates the screen without recomposition by hand. */
@Composable
internal fun rememberObservedReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    val read = { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }
    val updates = remember(resolver) {
        reducedMotionUpdates(read = read) { notify ->
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = notify()
            }
            resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
            val unregister: () -> Unit = { resolver.unregisterContentObserver(observer) }
            unregister
        }
    }
    return updates.collectAsState(initial = isReducedMotion(read())).value
}

/** True while the system animator scale is 0. Reads the theme's shared observer; outside the theme it observes on its own. */
@Composable
fun rememberReducedMotion(): Boolean = LocalReducedMotion.current ?: rememberObservedReducedMotion()

/**
 * Press feedback for buttons, chips and dock items: scale to 96% in 90ms, spring back. Feed it the same
 * [InteractionSource] the control's click handler uses.
 */
@Composable
fun Modifier.pressScale(interactionSource: InteractionSource): Modifier {
    val reduced = rememberReducedMotion()
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = pressScaleTarget(pressed, reduced),
        animationSpec = if (pressed) {
            tween(durationMillis = HelixMotion.PRESS_IN_MS)
        } else {
            spring(dampingRatio = 0.8f, stiffness = 700f)
        },
        label = "pressScale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
