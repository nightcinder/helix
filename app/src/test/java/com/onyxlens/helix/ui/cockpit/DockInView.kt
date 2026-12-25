package com.onyxlens.helix.ui.cockpit

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import org.junit.Assert.assertTrue

/** Every width a dock is tested at, from [first] to [last]. */
internal fun dockWidths(first: Int, last: Int): List<Int> = (first..last step 20).toList()

/** The buttons with these descriptions, which must all be there, next to each other and inside [widthDp]. */
internal fun ComposeContentTestRule.assertButtonsInView(names: List<String>, widthDp: Int) {
    val nodes = names.map { name ->
        val found = onAllNodes(hasClickAction() and isNamed(name)).fetchSemanticsNodes()
        // The dock is above everything else that could have the same name.
        name to found.minByOrNull { it.positionInRoot.y }
    }
    val places = nodes.map { (name, node) ->
        assertTrue("$name is missing at $widthDp", node != null)
        Triple(name, node!!.positionInRoot, node.size)
    }
    val scale = density.density
    places.forEach { (name, at, size) ->
        assertTrue("$name is out of view at $widthDp: $at", at.x >= 0f && at.x + size.width <= widthDp * scale)
        assertTrue("$name is too small at $widthDp: $size", size.width >= 48 * scale && size.height >= 48 * scale)
    }
    places.groupBy { it.second.y }.values.forEach { row ->
        row.sortedBy { it.second.x }.zipWithNext { (name, at, size), (next, nextAt, _) ->
            assertTrue("$name lies over $next at $widthDp", at.x + size.width <= nextAt.x)
        }
    }
}

/** Where the button with this description is, from side to side. */
internal fun ComposeContentTestRule.buttonSpan(name: String): ClosedFloatingPointRange<Float> {
    val node = onAllNodes(hasClickAction() and isNamed(name)).fetchSemanticsNodes().minBy { it.positionInRoot.y }
    return node.positionInRoot.x..node.positionInRoot.x + node.size.width
}

/** A dock item is described by its name, or by its name and its state. */
private fun isNamed(name: String) = SemanticsMatcher("is named $name") { node ->
    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any {
        it == name || it.startsWith("$name,")
    }
}

/** Which of these labels are drawn. */
internal fun ComposeContentTestRule.drawnLabels(labels: List<String>): List<String> = labels.filter { label ->
    onAllNodes(hasText(label), useUnmergedTree = true).fetchSemanticsNodes().any(SemanticsNode::isDrawn)
}

private val SemanticsNode.isDrawn: Boolean get() = layoutInfo.isPlaced && size.width > 0
