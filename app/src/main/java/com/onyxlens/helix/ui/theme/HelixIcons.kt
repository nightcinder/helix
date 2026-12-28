package com.onyxlens.helix.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private const val GRID = 24f
private const val STROKE = 1.75f

/** The three dots of the menu icon: at the normal stroke they are too faint to find. */
private const val DOT = 3f

/**
 * One outline icon on the 24 grid. [Icon][androidx.compose.material3.Icon] tints it, so the colour here is a
 * placeholder.
 */
private fun outline(
    name: String,
    path: String,
    mirrored: Boolean = false,
    filled: Boolean = false,
    stroke: Float = STROKE,
): Lazy<ImageVector> =
    lazy(LazyThreadSafetyMode.PUBLICATION) {
        ImageVector.Builder(
            name = "Helix.$name",
            defaultWidth = GRID.dp,
            defaultHeight = GRID.dp,
            viewportWidth = GRID,
            viewportHeight = GRID,
            autoMirror = mirrored,
        ).addPath(
            pathData = addPathNodes(path),
            fill = if (filled) SolidColor(Color.Black) else null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = stroke,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
    }

/** The only icon set in Helix: outlines, 1.75 stroke, round caps. Do not mix in Material icons. */
object HelixIcons {
    val Account by outline("Account", "M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM4 20.5c1-4 4-5.5 8-5.5s7 1.5 8 5.5")
    val Add by outline("Add", "M12 5v14M5 12h14")
    val ArrowUp by outline("ArrowUp", "M12 19V5M6 11l6-6 6 6")
    val AllLights by outline(
        "AllLights",
        "M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4" +
            "M17.3 17.3l1.4 1.4M18.7 5.3l-1.4 1.4M6.7 17.3l-1.4 1.4",
    )
    val Back by outline("Back", "M15 5l-7 7 7 7", mirrored = true)
    val Bell by outline("Bell", "M6 16v-5a6 6 0 0 1 12 0v5l2 2H4l2-2zM10 21h4")
    val Camera by outline("Camera", "M3 7h4l2-3h6l2 3h4v13H3zM12 9a4 4 0 1 0 0 8 4 4 0 0 0 0-8z")
    val Cast by outline("Cast", "M3 8V5h18v14h-7M3 12a7 7 0 0 1 7 7M3 16a3 3 0 0 1 3 3")
    val Check by outline("Check", "M5 12.5l4.5 4.5L19 7.5")
    val CheckCircle by outline("CheckCircle", "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM8 12.5l3 3 5-6")
    val ChevronDown by outline("ChevronDown", "M6 9l6 6 6-6")
    val ChevronRight by outline("ChevronRight", "M9 5l7 7-7 7", mirrored = true)
    val ChevronUp by outline("ChevronUp", "M6 15l6-6 6 6")
    val Chip by outline("Chip", "M7 7h10v10H7zM10 3v4M14 3v4M10 17v4M14 17v4M3 10h4M3 14h4M17 10h4M17 14h4")
    val Clipboard by outline("Clipboard", "M8 5H5v16h14V5h-3M8 3h8v4H8z")
    val Close by outline("Close", "M6 6l12 12M18 6L6 18")
    val Code by outline("Code", "M8 7l-5 5 5 5M16 7l5 5-5 5")
    val Cube by outline("Cube", "M12 3l8 4.5v9L12 21l-8-4.5v-9zM4 7.5l8 4.5 8-4.5M12 12v9")
    val Desktop by outline("Desktop", "M4 5h16v11H4zM10 20h4M12 16v4")
    val Curtain by outline("Curtain", "M3 4h18M5 4v16c3-3 5-8 5-16M19 4v16c-3-3-5-8-5-16")
    val Disc by outline("Disc", "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 9.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5z")
    val Enlarge by outline("Enlarge", "M14 4h6v6M20 4l-7 7M10 20H4v-6M4 20l7-7")
    val File by outline("File", "M6 3h8l4 4v14H6zM14 3v4h4M9 12h6M9 16h6")
    val Folder by outline("Folder", "M3 6h6l2 2.5h10V19H3z")
    val FullSpace by outline("FullSpace", "M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5")
    val Heart by outline(
        "Heart",
        "M12 20s-7.5-4.6-7.5-10A4.2 4.2 0 0 1 12 7.2 4.2 4.2 0 0 1 19.5 10c0 5.4-7.5 10-7.5 10z",
    )

    /** Filled only because a liked song must differ from one that is not. */
    val HeartFilled by outline(
        "HeartFilled",
        "M12 20s-7.5-4.6-7.5-10A4.2 4.2 0 0 1 12 7.2 4.2 4.2 0 0 1 19.5 10c0 5.4-7.5 10-7.5 10z",
        filled = true,
    )
    val HomeSpace by outline("HomeSpace", "M3 7h18v10H3z")
    val Host by outline("Host", "M5 5h14v10H5zM2.5 19h19")
    val Info by outline("Info", "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 11v5.5M12 7.5v.01")
    val Key by outline("Key", "M15 4a5 5 0 1 0-4.6 7L4 17.5V20h3v-2h2v-2h2l2.2-2.2A5 5 0 0 0 15 4zM16 8h.01")
    val Keyboard by outline("Keyboard", "M3 6h18v12H3zM7 10h.01M11 10h.01M15 10h.01M8 14h8")
    val Lock by outline("Lock", "M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3")
    val LockOpen by outline("LockOpen", "M6 11h12v9H6zM8.5 11V7.5a3.5 3.5 0 0 1 6.8-1.2")
    val Media by outline("Media", "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM10 8.5l5.5 3.5-5.5 3.5z")
    val House by outline("House", "M4 11l8-7 8 7v9h-5v-6H9v6H4z")
    val Lamp by outline(
        "Lamp",
        "M9 18h6M10 21h4M12 3a6 6 0 0 0-4 10.5c.8.8 1 1.5 1 2.5h6c0-1 .2-1.7 1-2.5A6 6 0 0 0 12 3z",
    )
    val Metrics by outline("Metrics", "M4 4h16v16H4zM8 16v-3M12 16V8M16 16v-5")
    val Minus by outline("Minus", "M6 12h12")
    val More by outline("More", "M12 5v.01M12 12v.01M12 19v.01", stroke = DOT)
    val Music by outline(
        "Music",
        "M9 17.5V6l10-2v11.5M9 17.5a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0zM19 15.5a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0z",
    )
    val Next by outline("Next", "M6 5v14l10-7zM19 5v14")
    val Pause by outline("Pause", "M8 5v14M16 5v14")
    val Play by outline("Play", "M7 4.5v15l12-7.5z")
    val PopOut by outline("PopOut", "M14 4h6v6M20 4l-9 9M10 5H5v14h14v-5", mirrored = true)
    val Power by outline("Power", "M12 3v9M7 6a8 8 0 1 0 10 0")
    val Previous by outline("Previous", "M18 5v14L8 12zM5 5v14")
    val Refresh by outline("Refresh", "M19 12a7 7 0 1 1-2-5M17.5 3v4.5H13")
    val Screen by outline("Screen", "M3 5h18v12H3zM9 21h6")
    val Search by outline("Search", "M10.5 4a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13zM15.5 15.5 20 20")
    val Server by outline("Server", "M4 4h16v7H4zM4 13h16v7H4zM8 7.5h.01M8 16.5h.01")
    val Settings by outline("Settings", "M4 7h10M18 7h2M4 17h2M10 17h10M14 4.5v5M6 14.5v5")
    val Shield by outline("Shield", "M12 3l8 3v6c0 4.5-3.4 7.8-8 9-4.6-1.2-8-4.5-8-9V6z")
    val Stack by outline("Stack", "M12 3 3 8l9 5 9-5-9-5zM3 13l9 5 9-5")
    val Stop by outline("Stop", "M6 6h12v12H6z")
    val Swap by outline("Swap", "M7 4L3 8l4 4M3 8h14M17 12l4 4-4 4M21 16H7")
    val Terminal by outline("Terminal", "M5 7l5 5-5 5M13 17h6")
    val Trackpad by outline("Trackpad", "M5 4h14v16H5zM5 15h14M12 15v5")
    val Warning by outline("Warning", "M12 4 2.5 20h19L12 4zM12 10v4M12 17v.5")
}
