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

enum class OverflowAction { DETACH, SETTINGS, REFRESH, TRACKPAD, SIGN_OUT }

/** One row of the overflow menu. [panelId] is set only for [OverflowAction.DETACH] rows. */
data class OverflowEntry(val action: OverflowAction, val label: String, val panelId: String? = null)

/**
 * Rows of the overflow menu in display order: Detach (Home Space only), Settings, Refresh homelab, Trackpad deck
 * (URXR only), Sign out.
 */
fun overflowMenuEntries(canDetach: Boolean, hasTrackpad: Boolean): List<OverflowEntry> = buildList {
    if (canDetach) {
        PanelNavState.DETACHABLE_PANELS.sortedBy { it.first != "stream" }.forEach { (panelId, label) ->
            add(OverflowEntry(OverflowAction.DETACH, "Detach ${label.lowercase()}", panelId))
        }
    }
    add(OverflowEntry(OverflowAction.SETTINGS, "Settings"))
    add(OverflowEntry(OverflowAction.REFRESH, "Refresh homelab"))
    if (hasTrackpad) add(OverflowEntry(OverflowAction.TRACKPAD, "Trackpad deck"))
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
) {
    /** Workspace and House are also what the right wing shows, so the wing follows when one of them is picked. */
    fun selectArea(next: CockpitArea): PanelNavState = copy(
        area = next,
        media = false,
        rightWing = RightWing.entries.firstOrNull { it.area == next } ?: rightWing,
    )

    /** Picking a right-wing tab also brings the workspace area to the front. */
    fun selectRightTab(tab: RightTab): PanelNavState = copy(rightTab = tab).selectArea(CockpitArea.WORKSPACE)

    /** Picking a terminal-wing tab also brings the terminal area to the front. */
    fun selectLeftTab(tab: LeftTab): PanelNavState = copy(leftTab = tab).selectArea(CockpitArea.TERMINAL)

    /** After a docker console / SSH tab is opened the terminal should be visible. */
    fun showTerminal(): PanelNavState = selectLeftTab(LeftTab.TERMINAL)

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
        listOf(area.ordinal, rightTab.ordinal, leftTab.ordinal, rightWing.ordinal, if (media) 1 else 0)

    companion object {
        /** Versions before House saved no right wing. */
        private const val SAVED_BEFORE_HOUSE = 3
        /** Then Media was a window and no place. */
        private const val SAVED_BEFORE_MEDIA = 4
        private const val SAVED_NOW = 5

        /** Null when [values] make no place, or a place that this build does not have. */
        fun fromSaveable(values: List<Int>, houseEnabled: Boolean = false): PanelNavState? {
            if (values.size !in SAVED_BEFORE_HOUSE..SAVED_NOW) return null
            val area = CockpitArea.entries.getOrNull(values[0])?.takeIf { it in cockpitAreas(houseEnabled) }
            val wing = RightWing.entries.getOrNull(values.getOrElse(SAVED_BEFORE_HOUSE) { 0 })
            return PanelNavState(
                area = area ?: return null,
                rightTab = RightTab.entries.getOrNull(values[1]) ?: return null,
                leftTab = LeftTab.entries.getOrNull(values[2]) ?: return null,
                rightWing = (wing ?: return null).takeIf { houseEnabled } ?: RightWing.WORKSPACE,
                media = values.getOrNull(SAVED_BEFORE_MEDIA) == 1,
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
