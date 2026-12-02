package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput

/**
 * The point to inspect for a gesture from [start] to [end]: the centre of the rectangle they span.
 *
 * The web bridge identifies the element at a point, not in a rectangle ([PlatformHooks.requestInspect]),
 * so a dragged region is answered by its centre. A tap is a region of zero size, so it is its own centre.
 */
internal fun selectionPoint(start: Offset, end: Offset): Offset = selectionRect(start, end).center

/** The rectangle spanned by two corners in any order: left <= right, top <= bottom, so it can be drawn. */
internal fun selectionRect(a: Offset, b: Offset): Rect =
    Rect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))

/**
 * A transparent layer over the preview while select mode is on. A tap selects the element under it; a
 * drag draws a rectangle from the first corner, and selects the element at the rectangle's centre
 * when the finger lifts (the spec's "finger drag from the first corner defines the rest").
 *
 * An earlier version also took a drag but collapsed it to a point after a threshold that needed
 * movement on both axes, so a horizontal drag was thrown away; this one has no threshold, the
 * rectangle is simply the two corners.
 *
 * @param onSelect receives the point to inspect, in device px relative to this layer.
 */
@Composable
fun SelectionOverlay(
    modifier: Modifier = Modifier,
    onSelect: (Float, Float) -> Unit,
) {
    var from by remember { mutableStateOf<Offset?>(null) }
    var to by remember { mutableStateOf<Offset?>(null) }
    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onSelect(it.x, it.y) })
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { from = it; to = it },
                    onDrag = { change, _ -> change.consume(); to = change.position },
                    onDragEnd = {
                        val a = from
                        val b = to
                        from = null
                        to = null
                        if (a != null && b != null) selectionPoint(a, b).let { onSelect(it.x, it.y) }
                    },
                    onDragCancel = { from = null; to = null },
                )
            }
    ) {
        val a = from
        val b = to
        if (a != null && b != null) {
            Canvas(Modifier.fillMaxSize()) {
                val r = selectionRect(a, b)
                drawRect(Color.White, r.topLeft, Size(r.width, r.height), style = Stroke(width = 2f))
            }
        }
    }
}
