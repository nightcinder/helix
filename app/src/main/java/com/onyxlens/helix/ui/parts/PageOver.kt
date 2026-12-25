@file:Suppress("FunctionNaming") // Compose UI conventions.

package com.onyxlens.helix.ui.parts

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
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

/**
 * Shows [page] over [content]. The page gets the keyboard focus, so that no key goes to what it covers.
 *
 * With [keepContent] the content stays composed under the page, where nobody can see, press or focus it: the picture of
 * a running stream is a surface of its own, and taking it away would mean building it again. [keysBack] says whether
 * the content gets the keyboard focus when the page closes: right for a picture, wrong for a screen where Enter starts
 * something.
 */
@Composable
fun <P : Any> PageOver(
    page: P?,
    sameWhen: (P) -> Any,
    keepContent: Boolean,
    keysBack: Boolean,
    modifier: Modifier = Modifier,
    pageContent: @Composable (P) -> Unit,
    content: @Composable () -> Unit,
) {
    val pageWithKeys: @Composable (P) -> Unit = { shown -> TakesTheKeys { pageContent(shown) } }
    if (!keepContent) {
        PanelPages(page, sameWhen, modifier, pageWithKeys, content)
        return
    }
    val covered = page != null
    val underneath = remember { FocusRequester() }
    Box(modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize().focusRequester(underneath).outOfReach(covered)) { content() }
        PanelPages(page, sameWhen, pageContent = pageWithKeys) {}
    }
    var wasCovered by remember { mutableStateOf(false) }
    val giveBack by rememberUpdatedState(keysBack)
    LaunchedEffect(covered) {
        if (wasCovered && !covered && giveBack) underneath.requestFocus()
        wasCovered = covered
    }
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
