package com.onyxlens.helix.ui.panels

/**
 * The top-level areas of the panel cockpit (nav destinations / Home Space tabs). The order is saved with the screen,
 * so a new one goes last.
 */
enum class CockpitArea(val title: String) {
    STREAM("Stream"),
    TERMINAL("Terminal"),
    WORKSPACE("Workspace"),
    HOUSE("House"),
}

/** The areas this build has, in the order they are drawn. */
fun cockpitAreas(houseEnabled: Boolean): List<CockpitArea> =
    CockpitArea.entries.filter { it != CockpitArea.HOUSE || houseEnabled }

/** What is in front in the right wing of Full Space. The order is saved with the screen. */
enum class RightWing(val area: CockpitArea) {
    WORKSPACE(CockpitArea.WORKSPACE),
    HOUSE(CockpitArea.HOUSE),
}

/** Tabs inside the right wing. */
enum class RightTab(val title: String) {
    WORKSPACE("Workspace"),
    ALERTS("Alerts"),
    METRICS("Metrics"),
}

/** Tabs inside the terminal (left) wing. */
enum class LeftTab(val title: String) {
    TERMINAL("Terminal"),
    SNIPPETS("Snippets"),
}

/**
 * What a wing slot shows. [DEFAULT] is the wing's own content (Terminal on the left, Workspace or House on the right);
 * the other values replace it with a media or Edge panel. The order is saved, so a new one goes last.
 */
enum class WingSlot(val title: String) {
    DEFAULT(""),
    MEDIA("Media"),
    EDGE("Edge"),
}

/** One choice of a wing's top bar. [house] picks House instead of Workspace for the right wing's default slot. */
data class WingChoice(val label: String, val slot: WingSlot, val house: Boolean = false)

/** What the left wing's top bar offers: its own terminal, or a media or Edge panel. */
fun leftWingChoices(): List<WingChoice> = listOf(
    WingChoice("Terminal", WingSlot.DEFAULT),
    WingChoice("Media", WingSlot.MEDIA),
    WingChoice("Edge", WingSlot.EDGE),
)

/** What the right wing's top bar offers: Workspace (and House when on), or a media or Edge panel. */
fun rightWingChoices(houseEnabled: Boolean): List<WingChoice> = buildList {
    add(WingChoice("Workspace", WingSlot.DEFAULT))
    if (houseEnabled) add(WingChoice("House", WingSlot.DEFAULT, house = true))
    add(WingChoice("Media", WingSlot.MEDIA))
    add(WingChoice("Edge", WingSlot.EDGE))
}

fun PanelNavState.leftWingChoice(): WingChoice =
    leftWingChoices().firstOrNull { it.slot == leftSlot } ?: leftWingChoices().first()

fun PanelNavState.rightWingChoice(houseEnabled: Boolean): WingChoice {
    val choices = rightWingChoices(houseEnabled)
    return when {
        rightSlot != WingSlot.DEFAULT -> choices.firstOrNull { it.slot == rightSlot && !it.house } ?: choices.first()
        rightWing == RightWing.HOUSE && houseEnabled -> choices.first { it.house }
        else -> choices.first { !it.house }
    }
}

/** True when a media panel already owns a wing, so the floating media panel and its centre swap stay off. */
val PanelNavState.mediaInWing: Boolean
    get() = leftSlot == WingSlot.MEDIA || rightSlot == WingSlot.MEDIA

/** Where the one Media host is on screen: in a wing, in the floating/compact column, enlarged in the centre, or off. */
enum class MediaSurface {
    OFF,
    LEFT_WING,
    RIGHT_WING,
    COMPACT,
    CENTER,
}

/**
 * One answer for Media visibility and playback. [surface] says whether and where Media is on screen, and [pauseVideo]
 * follows only that: the video pauses when Media leaves the screen, never just because it changed place.
 * [wingOwnsMedia] says a wing slot still holds Media even when that wing is hidden or covered, so dock presses and
 * Back can tell a hidden wing slot from an absent one.
 */
data class MediaPlacementState(
    val surface: MediaSurface,
    val pauseVideo: Boolean,
    val wingOwnsMedia: Boolean = false,
) {
    val inWing: Boolean get() = surface == MediaSurface.LEFT_WING || surface == MediaSurface.RIGHT_WING
    val onScreen: Boolean get() = surface != MediaSurface.OFF
}

/**
 * Where Media is on screen for Full Space and the glasses cockpit. A visible wing slot owns the host first (a wing
 * hidden by its dock toggle or covered by Settings leaves Media off); otherwise the floating panel / Media column
 * shows it ([columnOpen], [available]), enlarged in the centre when [enlarged] and no stream is under way, or compact
 * (hidden when something else, such as Settings, covers that column).
 */
fun mediaPlacementState(
    nav: PanelNavState,
    columnOpen: Boolean,
    available: Boolean,
    enlarged: Boolean,
    streamUnderWay: Boolean,
    compactHidden: Boolean = false,
    leftWingVisible: Boolean = true,
    rightWingVisible: Boolean = true,
): MediaPlacementState {
    val leftWingMedia = nav.leftSlot == WingSlot.MEDIA
    val rightWingMedia = nav.rightSlot == WingSlot.MEDIA
    val wingMedia = leftWingMedia || rightWingMedia
    val surface = when {
        wingMedia -> when {
            leftWingMedia && leftWingVisible -> MediaSurface.LEFT_WING
            rightWingMedia && rightWingVisible -> MediaSurface.RIGHT_WING
            else -> MediaSurface.OFF
        }
        !columnOpen || !available -> MediaSurface.OFF
        enlarged && !streamUnderWay -> MediaSurface.CENTER
        compactHidden -> MediaSurface.OFF
        else -> MediaSurface.COMPACT
    }
    return MediaPlacementState(
        surface = surface,
        pauseVideo = surface == MediaSurface.OFF,
        wingOwnsMedia = wingMedia,
    )
}

enum class OverflowAction { DETACH, SETTINGS, REFRESH, TRACKPAD, TRACKPAD_GUIDE, SIGN_OUT }

/** One row of the overflow menu. [panelId] is set only for [OverflowAction.DETACH] rows. */
data class OverflowEntry(val action: OverflowAction, val label: String, val panelId: String? = null)

/**
 * Rows of the overflow menu in display order: Detach (Home Space only), Settings, Refresh homelab, Trackpad deck,
 * Trackpad guide, Sign out. The deck and its guide show together when [hasTrackpad]; [hasTrackpadGuide] adds only
 * the guide for the glasses menu.
 */
fun overflowMenuEntries(
    canDetach: Boolean,
    hasTrackpad: Boolean,
    hasTrackpadGuide: Boolean = hasTrackpad,
): List<OverflowEntry> = buildList {
    if (canDetach) {
        PanelNavState.DETACHABLE_PANELS.sortedBy { it.first != "stream" }.forEach { (panelId, label) ->
            add(OverflowEntry(OverflowAction.DETACH, "Detach ${label.lowercase()}", panelId))
        }
    }
    add(OverflowEntry(OverflowAction.SETTINGS, "Settings"))
    add(OverflowEntry(OverflowAction.REFRESH, "Refresh homelab"))
    if (hasTrackpad) add(OverflowEntry(OverflowAction.TRACKPAD, "Trackpad deck"))
    if (hasTrackpadGuide) add(OverflowEntry(OverflowAction.TRACKPAD_GUIDE, "Trackpad guide"))
    add(OverflowEntry(OverflowAction.SIGN_OUT, "Sign out"))
}

/** The right wing after a press on one of the two dock items that share it. */
data class RightWingPress(val nav: PanelNavState, val visible: Boolean)

/**
 * Pressing the item that is in front hides the wing. Any other press opens the wing at that item. The tab of Home Space
 * goes along only when it is at the other one of the two: who came from the stream goes back to the stream.
 */
fun pressRightWing(nav: PanelNavState, wing: RightWing, wingVisible: Boolean): RightWingPress =
    if (wingVisible && nav.rightWing == wing) {
        RightWingPress(nav, visible = false)
    } else {
        val tabGoesAlong = RightWing.entries.any { it.area == nav.area }
        RightWingPress(if (tabGoesAlong) nav.selectArea(wing.area) else nav.copy(rightWing = wing), visible = true)
    }

/** Immutable navigation state shared by the phone, Home Space and Full Space layouts. */
data class PanelNavState(
    val area: CockpitArea = CockpitArea.STREAM,
    val rightTab: RightTab = RightTab.WORKSPACE,
    val leftTab: LeftTab = LeftTab.TERMINAL,
    val rightWing: RightWing = RightWing.WORKSPACE,
    /** Media lies over [area] on the phone and in Home Space. Picking an area takes it away. */
    val media: Boolean = false,
    /** What the left wing shows: its terminal by default, else Media or Edge. */
    val leftSlot: WingSlot = WingSlot.DEFAULT,
    /** What the right wing shows: its Workspace/House by default, else Media or Edge. */
    val rightSlot: WingSlot = WingSlot.DEFAULT,
) {
    /** Workspace and House are also what the right wing shows, so the wing follows when one of them is picked. */
    fun selectArea(next: CockpitArea): PanelNavState = copy(
        area = next,
        media = false,
        rightWing = RightWing.entries.firstOrNull { it.area == next } ?: rightWing,
    )

    /** Picking a right-wing tab also brings the workspace area to the front. */
    fun selectRightTab(tab: RightTab): PanelNavState =
        copy(rightTab = tab, rightSlot = WingSlot.DEFAULT, rightWing = RightWing.WORKSPACE)
            .selectArea(CockpitArea.WORKSPACE)

    /** Picking a terminal-wing tab also brings the terminal area to the front. */
    fun selectLeftTab(tab: LeftTab): PanelNavState =
        copy(leftTab = tab, leftSlot = WingSlot.DEFAULT).selectArea(CockpitArea.TERMINAL)

    /** After a docker console / SSH tab is opened the terminal should be visible. */
    fun showTerminal(): PanelNavState = selectLeftTab(LeftTab.TERMINAL)

    /**
     * Picks the left wing's content. Media and Edge are exclusive: if the other wing holds the same one it returns
     * to its default content, so one panel host is never drawn twice.
     */
    fun selectLeftSlot(slot: WingSlot): PanelNavState = copy(
        leftSlot = slot,
        rightSlot = if (slot != WingSlot.DEFAULT && rightSlot == slot) WingSlot.DEFAULT else rightSlot,
    )

    /** Picks the right wing's content. [house] picks House for the default slot; exclusive like [selectLeftSlot]. */
    fun selectRightSlot(slot: WingSlot, house: Boolean = false): PanelNavState = copy(
        rightSlot = slot,
        rightWing = if (slot == WingSlot.DEFAULT) {
            if (house) RightWing.HOUSE else RightWing.WORKSPACE
        } else {
            rightWing
        },
        leftSlot = if (slot != WingSlot.DEFAULT && leftSlot == slot) WingSlot.DEFAULT else leftSlot,
    )

    /** Returns whichever wing holds [slot] to its default content. The right wing keeps House when it was House. */
    fun closeSlot(slot: WingSlot): PanelNavState {
        if (slot == WingSlot.DEFAULT) return this
        var next = this
        if (leftSlot == slot) next = next.copy(leftSlot = WingSlot.DEFAULT)
        if (rightSlot == slot) {
            next = next.selectRightSlot(WingSlot.DEFAULT, house = rightWing == RightWing.HOUSE)
        }
        return next
    }

    /**
     * Opens Workspace at its alerts. A page with logs or an editor covers them, so whoever calls this also closes
     * that page; one with unsaved text asks first.
     */
    fun showAlerts(): PanelNavState = selectRightTab(RightTab.ALERTS)

    val alertsInFront: Boolean
        get() = !media && area == CockpitArea.WORKSPACE && rightTab == RightTab.ALERTS

    /** The same in Full Space, where the wing counts and not the area. */
    val alertsInWing: Boolean
        get() = rightWing == RightWing.WORKSPACE && rightTab == RightTab.ALERTS

    /** On wide screens terminal and right wing share one split pane. */
    val isSplitArea: Boolean
        get() = area == CockpitArea.TERMINAL || area == CockpitArea.WORKSPACE

    fun toSaveable(): List<Int> =
        listOf(
            area.ordinal,
            rightTab.ordinal,
            leftTab.ordinal,
            rightWing.ordinal,
            if (media) 1 else 0,
            leftSlot.ordinal,
            rightSlot.ordinal,
        )

    companion object {
        /** Versions before House saved no right wing. */
        private const val SAVED_BEFORE_HOUSE = 3
        /** Then Media was a window and no place. */
        private const val SAVED_BEFORE_MEDIA = 4
        private const val SAVED_NOW = 7

        /** Null when [values] make no place, or a place that this build does not have. */
        fun fromSaveable(values: List<Int>, houseEnabled: Boolean = false): PanelNavState? {
            val size = values.size
            if (size !in SAVED_BEFORE_HOUSE..SAVED_NOW || size == SAVED_NOW - 1) return null
            val area = CockpitArea.entries.getOrNull(values[0])?.takeIf { it in cockpitAreas(houseEnabled) }
            val wing = RightWing.entries.getOrNull(values.getOrElse(SAVED_BEFORE_HOUSE) { 0 })
            val leftSlot = if (size >= SAVED_NOW) {
                WingSlot.entries.getOrNull(values[5]) ?: return null
            } else {
                WingSlot.DEFAULT
            }
            val rightSlot = if (size >= SAVED_NOW) {
                WingSlot.entries.getOrNull(values[6]) ?: return null
            } else {
                WingSlot.DEFAULT
            }
            if (leftSlot != WingSlot.DEFAULT && leftSlot == rightSlot) return null
            return PanelNavState(
                area = area ?: return null,
                rightTab = RightTab.entries.getOrNull(values[1]) ?: return null,
                leftTab = LeftTab.entries.getOrNull(values[2]) ?: return null,
                rightWing = (wing ?: return null).takeIf { houseEnabled } ?: RightWing.WORKSPACE,
                media = values.getOrNull(SAVED_BEFORE_MEDIA) == 1,
                leftSlot = leftSlot,
                rightSlot = rightSlot,
            )
        }

        /** Maps the `helix_panel_id` launch extra to a start area. */
        fun areaForPanelId(panelId: String?): CockpitArea = when (panelId) {
            "terminal" -> CockpitArea.TERMINAL
            "workspace" -> CockpitArea.WORKSPACE
            else -> CockpitArea.STREAM
        }

        /** Panel ids offered as Home Space detach actions, paired with their button labels. */
        val DETACHABLE_PANELS: List<Pair<String, String>> = listOf(
            "terminal" to "Terminal",
            "workspace" to "Workspace",
            "stream" to "Stream",
        )

        /**
         * One selected host for every selector: the dashboard selection wins. Returns the id the workspace
         * view-model must be switched to, or null when it already matches (or nothing is selected).
         */
        fun workspaceHostToSync(dashboardSelectedId: Long?, workspaceSelectedId: Long?): Long? =
            dashboardSelectedId?.takeIf { it != workspaceSelectedId }

        /** The host that Snippets begins with: that of the active terminal tab, else the selected one. */
        fun firstSnippetHostId(activeTabHostId: Long?, selectedHostId: Long?): Long? =
            activeTabHostId ?: selectedHostId
    }
}
