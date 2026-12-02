package com.onyxlens.helix.core.spatial

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Guards the USB attach wiring in the manifest and in `res/xml/usb_device_filter.xml`.
 *
 * Both mistakes are silent at runtime, which is why they get a unit test:
 * - a filter without `CATEGORY_DEFAULT` never resolves, because the system starts
 *   `android.hardware.usb.action.USB_DEVICE_ATTACHED` as an implicit activity intent and activity-start
 *   resolution forces `PackageManager.MATCH_DEFAULT_ONLY`;
 * - wrong vendor/product ids simply never match the glasses.
 */
class UrxrUsbAttachFilterTest {

    private fun moduleFile(relativePath: String): File {
        val candidates = listOf(File(relativePath), File("app/$relativePath"))
        return candidates.firstOrNull { it.isFile }
            ?: error("Cannot find $relativePath from ${File(".").absolutePath}")
    }

    private fun parse(relativePath: String): Element {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        return factory.newDocumentBuilder().parse(moduleFile(relativePath)).documentElement
    }

    private fun Element.children(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun Element.attr(name: String): String = getAttribute("android:$name")

    @Test
    fun manifestDeclaresUsbAttachFilterWithDefaultCategoryAndFilterResource() {
        val manifest = parse("src/main/AndroidManifest.xml")

        val attachFilters = manifest.children("intent-filter").filter { filter ->
            filter.children("action").any { it.attr("name") == ACTION_USB_DEVICE_ATTACHED }
        }
        assertEquals("exactly one USB attach intent-filter", 1, attachFilters.size)

        val filter = attachFilters.single()
        val categories = filter.children("category").map { it.attr("name") }
        assertTrue(
            "USB attach filter needs android.intent.category.DEFAULT, otherwise the implicit " +
                "activity start cannot resolve to MainActivity",
            categories.contains(CATEGORY_DEFAULT),
        )

        val activity = filter.parentNode as Element
        assertEquals("activity", activity.tagName)
        val metaData = activity.children("meta-data")
            .filter { it.attr("name") == ACTION_USB_DEVICE_ATTACHED }
        assertEquals("USB attach meta-data on MainActivity", 1, metaData.size)
        assertEquals("@xml/usb_device_filter", metaData.single().attr("resource"))
    }

    @Test
    fun deviceFilterIdsMatchUrxrUsbBulkSpec() {
        val resources = parse("src/main/res/xml/usb_device_filter.xml")

        val declared = resources.children("usb-device").map { element ->
            element.getAttribute("vendor-id").toInt() to element.getAttribute("product-id").toInt()
        }.toSet()

        val expected = setOf(
            UrxrUsbBulkSpec.VID to UrxrUsbBulkSpec.PID,
            UrxrUsbBulkSpec.DEV_VID to UrxrUsbBulkSpec.DEV_PID,
        )
        assertEquals("res/xml/usb_device_filter.xml must list exactly the UrxrUsbBulkSpec devices", expected, declared)

        // The raw decimals in the XML are easy to get wrong; keep the spec as the source of truth.
        assertEquals(14106, UrxrUsbBulkSpec.VID)
        assertEquals(257, UrxrUsbBulkSpec.PID)
        assertEquals(8711, UrxrUsbBulkSpec.DEV_VID)
        assertEquals(6, UrxrUsbBulkSpec.DEV_PID)

        declared.forEach { (vendorId, productId) ->
            assertTrue(
                "0x${vendorId.toString(16)}:0x${productId.toString(16)} must match UrxrUsbBulkSpec",
                UrxrUsbBulkSpec.matchesDevice(vendorId, productId),
            )
        }
    }

    private companion object {
        const val ACTION_USB_DEVICE_ATTACHED = "android.hardware.usb.action.USB_DEVICE_ATTACHED"
        const val CATEGORY_DEFAULT = "android.intent.category.DEFAULT"
    }
}
