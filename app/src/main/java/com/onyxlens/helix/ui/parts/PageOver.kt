@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.parts

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import com.onyxlens.helix.ui.theme.HelixPanel

/**
 * Shows [page] over [content]. The page takes the keyboard focus, every press and Back, so nothing reaches what it
 * covers. The [content] stays composed under it and comes back as it was left: the picture of a running stream, an open
 * detail, a place in a list. [keysBack] gives the content the keyboard focus when the page closes. Only for content
 * that is the picture of a running stream: anywhere else the focus lands on a button, and Enter presses it.
 */
@Composable
fun <P : Any> PageOver(
    page: P?,
    sameWhen: (P) -> Any,
    modifier: Modifier = Modifier,
    keysBack: Boolean = false,
    pageContent: @Composable (P) -> Unit,
    content: @Composable () -> Unit,
) {
    val covered = page != null
    val underneath = remember { FocusRequester() }
    Box(modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize().focusRequester(underneath).outOfReach(covered)) {
            WithoutBack(covered, content)
        }
        PanelPages(
            page = page,
            sameWhen = sameWhen,
            // A Surface also takes the presses on its empty parts.
            pageContent = { shown ->
                Surface(color = HelixPanel, modifier = Modifier.fillMaxSize()) { TakesTheKeys { pageContent(shown) } }
            },
        ) {}
    }
    var wasCovered by remember { mutableStateOf(false) }
    val giveBack by rememberUpdatedState(keysBack)
    LaunchedEffect(covered) {
        if (wasCovered && !covered && giveBack) underneath.requestFocus()
        wasCovered = covered
    }
}

/** The last one to ask for Back gets it, and what is covered can be the last. So Back is off there while [covered]. */
@Composable
private fun WithoutBack(covered: Boolean, content: @Composable () -> Unit) {
    val window = LocalNavigationEventDispatcherOwner.current ?: return content()
    val back = rememberNavigationEventDispatcherOwner(enabled = !covered, parent = window)
    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides back, content = content)
}

/** While [covered] neither a screen reader nor the keyboard focus gets in, also when something inside asks for it. */
@Composable
private fun Modifier.outOfReach(covered: Boolean): Modifier {
    val closed by rememberUpdatedState(covered)
    return focusProperties { onEnter = { if (closed) cancelFocusChange() } }
        .focusGroup()
        .then(if (covered) Modifier.clearAndSetSemantics {} else Modifier)
}

@Composable
private fun TakesTheKeys(content: @Composable () -> Unit) {
    val focus = remember { FocusRequester() }
    Box(modifier = Modifier.fillMaxSize().focusRequester(focus).focusable()) { content() }
    LaunchedEffect(focus) { focus.requestFocus() }
}
