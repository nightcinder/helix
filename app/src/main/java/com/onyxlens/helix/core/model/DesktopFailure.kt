package com.onyxlens.helix.core.model

import androidx.compose.runtime.Immutable

/** What went wrong with one desktop session. [detail] is already safe to show: no address or response body. */
@Immutable
data class DesktopFailure(
    val kind: Kind,
    val detail: String? = null,
) {
    enum class Kind {
        SIGNED_OUT,
        UNREACHABLE,
        PAGE_FAILED,
        CONNECTION_LOST,
        SESSION_ENDED,
        RENDERER_DIED,
        REFUSED,
    }
}
