package com.onyxlens.helix.ui.desktop

import com.onyxlens.helix.core.model.DesktopFailure

/** What a failed desktop shows: always a title, a reason and one action. */
internal data class DesktopNotice(
    val title: String,
    val detail: String,
    val action: DesktopNoticeAction,
)

internal enum class DesktopNoticeAction(val label: String) {
    RETRY("Retry"),
    RELOAD("Reload"),
    SIGN_IN_AGAIN("Sign in again"),
}

/** Pure copy for every failure case; existing sign-in-again words are kept for an expired Termix sign-in. */
internal fun desktopNotice(failure: DesktopFailure): DesktopNotice = when (failure.kind) {
    DesktopFailure.Kind.SIGNED_OUT -> DesktopNotice(
        title = "Sign in again",
        detail = failure.detail ?: "Sign in to Termix again, then try again.",
        action = DesktopNoticeAction.SIGN_IN_AGAIN,
    )
    DesktopFailure.Kind.RENDERER_DIED -> DesktopNotice(
        title = "The desktop stopped",
        detail = "Its page process ended. Reload it to continue.",
        action = DesktopNoticeAction.RELOAD,
    )
    DesktopFailure.Kind.CONNECTION_LOST -> DesktopNotice(
        title = "Lost the desktop",
        detail = failure.detail ?: "The connection to the desktop closed.",
        action = DesktopNoticeAction.RETRY,
    )
    DesktopFailure.Kind.SESSION_ENDED -> DesktopNotice(
        title = "The desktop session ended",
        detail = failure.detail ?: "This desktop session has ended.",
        action = DesktopNoticeAction.RETRY,
    )
    DesktopFailure.Kind.PAGE_FAILED -> DesktopNotice(
        title = "Could not open the desktop",
        detail = failure.detail ?: "The desktop page did not load.",
        action = DesktopNoticeAction.RETRY,
    )
    DesktopFailure.Kind.UNREACHABLE -> DesktopNotice(
        title = "Could not open the desktop",
        detail = failure.detail ?: "The desktop could not be reached.",
        action = DesktopNoticeAction.RETRY,
    )
    DesktopFailure.Kind.REFUSED -> DesktopNotice(
        title = "Could not open the desktop",
        detail = failure.detail ?: "Termix refused to open the desktop.",
        action = DesktopNoticeAction.RETRY,
    )
}
