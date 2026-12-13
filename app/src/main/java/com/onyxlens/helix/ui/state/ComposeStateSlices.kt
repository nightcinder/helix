package com.onyxlens.helix.ui.state

import android.annotation.SuppressLint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Observes a distinct derived slice of a [StateFlow] with lifecycle awareness so unrelated
 * upstream field changes do not trigger recomposition at the call site.
 */
@Composable
fun <T, R> StateFlow<T>.collectSliceWithLifecycle(
    key: Any? = Unit,
    selector: (T) -> R,
): State<R> {
    val (flow, initial) = remember(this, key) {
        map(selector).distinctUntilChanged() to readInitialValue(selector)
    }
    return flow.collectAsStateWithLifecycle(initialValue = initial)
}

/**
 * Non-lifecycle variant of [collectSliceWithLifecycle] for custom hosts such as external
 * `Presentation` displays where standard `collectAsState()` lifecycle semantics apply.
 */
@Composable
fun <T, R> StateFlow<T>.collectSlice(
    key: Any? = Unit,
    selector: (T) -> R,
): State<R> {
    val (flow, initial) = remember(this, key) {
        map(selector).distinctUntilChanged() to readInitialValue(selector)
    }
    return flow.collectAsState(initial = initial)
}

@SuppressLint("StateFlowValueCalledInComposition")
private fun <T, R> StateFlow<T>.readInitialValue(selector: (T) -> R): R = selector(value)
