package com.pilerks1.tenbitrec.ui.camera.settings

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt

/**
 * A [header] that scrolls away before the full-height [body] scrolls, and returns once the body is
 * back at its top. Dragging anything that doesn't scroll itself, such as the header or the body's
 * tabs, moves the header too.
 */
@Composable
internal fun CollapsingHeaderLayout(
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit,
    body: @Composable () -> Unit
) {
    val state = remember { CollapsingHeaderState() }
    Layout(
        content = {
            Box { header() }
            Box { body() }
        },
        modifier = modifier
            .clipToBounds()
            .scrollable(rememberScrollableState(state::scrollBy), Orientation.Vertical)
            .nestedScroll(state.connection)
    ) { (headerMeasurable, bodyMeasurable), constraints ->
        val headerPlaceable = headerMeasurable.measure(
            Constraints(minWidth = constraints.maxWidth, maxWidth = constraints.maxWidth)
        )
        val bodyPlaceable = bodyMeasurable.measure(Constraints.fixed(constraints.maxWidth, constraints.maxHeight))
        state.height = headerPlaceable.height.toFloat()
        layout(constraints.maxWidth, constraints.maxHeight) {
            val top = state.offset.coerceAtLeast(-state.height).roundToInt()
            headerPlaceable.place(0, top)
            bodyPlaceable.place(0, top + headerPlaceable.height)
        }
    }
}

private class CollapsingHeaderState {
    var height = 0f
    /** 0 while fully shown, down to minus [height] while hidden. */
    var offset by mutableFloatStateOf(0f)
        private set

    /** Moves the header by up to [delta] and returns how far it moved. */
    fun scrollBy(delta: Float): Float {
        val start = offset.coerceAtLeast(-height)
        offset = (start + delta).coerceIn(-height, 0f)
        return offset - start
    }

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (available.y < 0f) Offset(0f, scrollBy(available.y)) else Offset.Zero

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (available.y > 0f) Offset(0f, scrollBy(available.y)) else Offset.Zero
    }
}
