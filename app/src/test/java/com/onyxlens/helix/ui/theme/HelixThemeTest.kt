package com.onyxlens.helix.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.ui.toHelixStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HelixThemeTest {
    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    private fun roles(scheme: ColorScheme): Map<String, Long> = ColorScheme::class.java.methods
        .filter { it.name.startsWith("get") }
        .filter { it.parameterCount == 0 && it.returnType == Long::class.javaPrimitiveType }
        .associate { it.name.substringBefore('-') to it.invoke(scheme) as Long }

    @Test
    fun `no Material role keeps its purple-grey baseline`() {
        val baseline = roles(darkColorScheme())
        val helix = roles(HelixColorScheme)
        assertTrue("found only ${helix.size} roles", helix.size >= 36)
        // Black is Material's scrim and ours.
        val left = helix.filter { (name, value) -> name != "getScrim" && baseline[name] == value }.keys
        assertEquals(emptySet<String>(), left)
    }

    @Test
    fun `text is readable on every surface it sits on`() {
        val surfaces = listOf(HelixPanel, HelixHeader, HelixTile, HelixControl, HelixSelected)
        surfaces.forEach { s ->
            assertTrue("text on $s", contrast(HelixText, s) >= 4.5f)
            assertTrue("strong on $s", contrast(HelixTextStrong, s) >= 4.5f)
        }
        listOf(HelixPanel, HelixHeader, HelixTile).forEach { s ->
            listOf(HelixTextSecondary, HelixHealthy, HelixWarning, HelixError).forEach { c ->
                assertTrue("$c on $s", contrast(c, s) >= 4.5f)
            }
        }
        val s = HelixColorScheme
        listOf(
            s.onPrimary to s.primary,
            s.onError to s.error,
            s.onTertiary to s.tertiary,
            s.onErrorContainer to s.errorContainer,
            s.onTertiaryContainer to s.tertiaryContainer,
            HelixError to HelixErrorContainer,
        ).forEach { (on, bg) -> assertTrue("$on on $bg", contrast(on, bg) >= 4.5f) }
    }

    @Test
    fun `Material puts primary text on every panel and tile`() {
        val s = HelixColorScheme
        listOf(
            s.surface, s.surfaceContainerLow, s.surfaceContainer, s.surfaceContainerHigh, s.surfaceContainerHighest,
        ).forEach { assertEquals("content on $it", HelixText, s.contentColorFor(it)) }
    }

    @Test
    fun `control outlines reach three to one`() {
        listOf(HelixPanel, HelixTile).forEach { assertTrue(contrast(HelixOutline, it) >= 3f) }
    }

    @Test
    fun `no text style is under 14sp`() {
        val t = HelixTypography
        listOf(
            t.displayLarge, t.displayMedium, t.displaySmall, t.headlineLarge, t.headlineMedium, t.headlineSmall,
            t.titleLarge, t.titleMedium, t.titleSmall, t.bodyLarge, t.bodyMedium, t.bodySmall,
            t.labelLarge, t.labelMedium, t.labelSmall,
        ).forEach {
            assertTrue(it.fontSize.value >= 14f)
            assertEquals(0.sp, it.letterSpacing)
            assertEquals(HelixFontFamily, it.fontFamily)
        }
    }

    @Test
    fun `no two statuses draw the same dot, and unknown differs from healthy in shape`() {
        val looks = HelixStatus.entries.map { it.color to it.hollow }
        assertEquals(looks.size, looks.toSet().size)
        assertTrue(HelixStatus.Unknown.hollow)
        assertFalse(HelixStatus.Healthy.hollow)
        // The dot also sits on selected tabs and tiles; 3:1 is the floor for a graphic.
        HelixStatus.entries.forEach { status ->
            listOf(HelixPanel, HelixTile, HelixSelected).forEach { ground ->
                assertTrue("$status on $ground", contrast(status.color, ground) >= 3f)
            }
        }
    }

    @Test
    fun `every host status has its own meaning on the dot`() {
        assertEquals(HelixStatus.Healthy, HostStatus.ONLINE.toHelixStatus())
        assertEquals(HelixStatus.Warning, HostStatus.SLEEPING.toHelixStatus())
        assertEquals(HelixStatus.Error, HostStatus.OFFLINE.toHelixStatus())
        assertEquals(HelixStatus.Unknown, HostStatus.UNKNOWN.toHelixStatus())
    }

    @Test
    fun `selected items share one look and idle ones follow their ground`() {
        assertEquals(helixItemColors(true), helixItemColors(true, idleContainer = HelixTile))
        assertEquals(HelixSelected, helixItemColors(true).container)
        assertEquals(null, helixItemColors(false).edge)
        assertEquals(HelixEdge.Tile, helixItemColors(false, idleContainer = HelixTile).edge)
    }

    @Test
    fun `hover keeps text readable on the action fill`() {
        val hovered = HelixOnAction.copy(alpha = HelixStateLayer.hoveredAlpha).compositeOver(HelixAction)
        assertTrue(contrast(HelixOnAction, hovered) >= 4.5f)
    }

    @Test
    fun `every icon parses`() {
        val getters = HelixIcons::class.java.methods.filter {
            it.name.startsWith("get") && it.returnType.simpleName == "ImageVector"
        }
        assertTrue(getters.size >= 50)
        getters.forEach { it.invoke(HelixIcons) }
    }
}
