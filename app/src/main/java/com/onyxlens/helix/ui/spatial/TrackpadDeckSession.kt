package com.onyxlens.helix.ui.spatial

import com.onyxlens.helix.core.spatial.WorkspaceDisplayBackend
import com.onyxlens.helix.ui.state.SpatialUiState

/**
 * Which glasses attachment a dismissed trackpad deck belongs to.
 *
 * The phone being a trackpad is the normal state while the glasses are attached, but "Back to cockpit"
 * must stick: the owner backed out on purpose and a recomposition (or a stream state change) must not
 * flip the deck back on. Dismissal is therefore remembered against a *session key*, and the key only
 * changes on a new attach or a new glasses presentation, never on recomposition.
 */

/** Stable identity of the glasses attachment, or null when no glasses backend is active. */
fun glassesBackendIdentity(backend: WorkspaceDisplayBackend): String? = when (backend) {
    is WorkspaceDisplayBackend.Urxr3Dof ->
        if (backend.viaUsb) {
            "urxr-usb:${backend.vendorId ?: -1}:${backend.productId ?: -1}"
        } else {
            // DP Alt Mode: the display itself is the identity; no USB ids exist to record.
            "urxr-display:${backend.displayId ?: -1}"
        }
    else -> null
}

/**
 * Epoch of the current glasses session. Bumped only when the session changes:
 * - glasses appear or disappear (attach / detach), detected from the display or USB backend, and
 * - a presentation comes up (false -> true), so a deck dismissed before the glasses presented returns.
 *
 * Pure on purpose: the caller keeps the counter in [SpatialUiState] and both owners of the state
 * (backend detection on the probe thread, presentation attach on the main thread) call this.
 */
fun nextGlassesSessionEpoch(
    currentEpoch: Long,
    wasGlasses: Boolean,
    isGlasses: Boolean,
    presentationWasActive: Boolean = false,
    presentationIsActive: Boolean = false,
): Long {
    val glassesChanged = wasGlasses != isGlasses
    val presentationCameUp = !presentationWasActive && presentationIsActive
    return if (glassesChanged || presentationCameUp) currentEpoch + 1 else currentEpoch
}

/** Key the deck dismissal is stored under, or null when no glasses backend is active. */
fun trackpadDeckSessionKey(state: SpatialUiState): String? {
    val identity = glassesBackendIdentity(state.displayBackend) ?: return null
    return "$identity@${state.glassesSessionEpoch}"
}

/**
 * True while the phone should be the glasses trackpad: glasses active and the owner has not backed out
 * of this session. A new attach or presentation yields a new key, so the deck returns.
 */
fun shouldShowTrackpadDeck(state: SpatialUiState, dismissedSessionKey: String?): Boolean {
    if (!state.isUrxrGlasses) return false
    val sessionKey = trackpadDeckSessionKey(state) ?: return false
    return sessionKey != dismissedSessionKey
}
