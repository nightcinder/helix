@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.parts

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.onyxlens.helix.ui.cockpit.DockTouchTarget
import com.onyxlens.helix.ui.theme.HelixHeader
import com.onyxlens.helix.ui.theme.HelixIcons
import com.onyxlens.helix.ui.theme.HelixMotion
import com.onyxlens.helix.ui.theme.HelixPanel
import com.onyxlens.helix.ui.theme.HelixText
import com.onyxlens.helix.ui.theme.rememberReducedMotion

private const val PAGE_SCALE = 0.965f
private const val PAGE_CLOSE_MS = 170

/**
 * Shows [page] over [content], or [content] alone while it is null. One panel holds both, so nothing opens a window.
 * [sameWhen] says which pages are one page: a change inside one does not run the transition again.
 */
@Composable
fun <P : Any> PanelPages(
    page: P?,
    sameWhen: (P) -> Any,
    modifier: Modifier = Modifier,
    pageContent: @Composable (P) -> Unit,
    content: @Composable () -> Unit,
) {
    val reduced = rememberReducedMotion()
    AnimatedContent(
        targetState = page,
        contentKey = { it?.let(sameWhen) },
        transitionSpec = { pageTransition(opening = targetState != null, reduced = reduced) },
        label = "panelPage",
        modifier = modifier.fillMaxSize(),
    ) { shown -> if (shown == null) content() else pageContent(shown) }
}

private fun pageTransition(opening: Boolean, reduced: Boolean): ContentTransform {
    val open = tween<Float>(HelixMotion.STANDARD_MS, easing = HelixMotion.StandardEasing)
    val close = tween<Float>(PAGE_CLOSE_MS, easing = HelixMotion.ExitEasing)
    return if (opening) {
        val enter = if (reduced) fadeIn(open) else fadeIn(open) + scaleIn(open, initialScale = PAGE_SCALE)
        // What is under the page stays until the page covers it.
        val hold = fadeOut(snap(delayMillis = HelixMotion.STANDARD_MS))
        ContentTransform(enter, hold, targetContentZIndex = 1f, sizeTransform = null)
    } else {
        val exit = if (reduced) fadeOut(close) else fadeOut(close) + scaleOut(close, targetScale = PAGE_SCALE)
        ContentTransform(EnterTransition.None, exit, targetContentZIndex = 0f, sizeTransform = null)
    }
}

/** Under this a title and the actions of a page do not fit beside each other: the actions get a line of their own. */
private val ActionsBesideTitle = 520.dp

/** A page inside a panel: a header with the way back, then the page. Back on the device does the same as the arrow. */
@Composable
fun PanelPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onBack)
    Column(modifier = modifier.fillMaxSize().background(HelixPanel)) {
        PageHeader(title, onBack, actions)
        content()
    }
}

@Composable
private fun PageHeader(title: String, onBack: () -> Unit, actions: (@Composable () -> Unit)?) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().background(HelixHeader)) {
        val beside = maxWidth >= ActionsBesideTitle
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(DockTouchTarget)) {
                    Icon(HelixIcons.Back, contentDescription = "Back", modifier = Modifier.size(20.dp))
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = HelixText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                if (beside) actions?.invoke()
            }
            if (!beside && actions != null) {
                FlowRow(modifier = Modifier.padding(start = 12.dp, end = 4.dp, bottom = 4.dp)) { actions() }
            }
        }
    }
}
