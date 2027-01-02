package com.hereliesaz.ideaz.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.hereliesaz.ideaz.ui.delegates.SelectionMark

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

/** Dot diameter of the selection outline. */
private val OUTLINE_WIDTH = 4.dp

/** Time for the dots to advance one place. */
private const val MARCH_MILLIS = 400

/**
 * Dash intervals for a dotted stroke [width] px wide: a near-zero dash, which a round cap turns into a
 * dot, then a gap leaving one dot's width of daylight. Their sum is the distance at which the marching
 * animation repeats without a jump.
 */
internal fun dottedIntervals(width: Float): FloatArray = floatArrayOf(0.01f, width * 2)

/** A tap's dot: the diameter of a 48 dp touch target. */
internal const val MARK_TOUCH_RADIUS_DP = 24f

/** How fast a held circle's radius grows. */
private const val MARK_GROWTH_DP_PER_SECOND = 120f

/** Radius of the mark after [heldMillis]: the touch dot until [longPressMillis], then growing without limit. */
internal fun markRadiusDp(heldMillis: Long, longPressMillis: Long): Float =
    MARK_TOUCH_RADIUS_DP + (heldMillis - longPressMillis).coerceAtLeast(0) * MARK_GROWTH_DP_PER_SECOND / 1000f

/**
 * A transparent layer over the preview while select mode is on. A tap leaves a touch-sized dot and
 * selects the element under it. Holding grows the dot into a circle for as long as the finger is down,
 * and selects the element at its centre. A drag draws a rectangle from the first corner and selects the
 * element at the rectangle's centre.
 *
 * Outlines are marching dotted lines drawn as white with [BlendMode.Difference], so each dot is the
 * inverse of whatever is behind it.
 *
 * @param onSelect receives the point to inspect, in px relative to this layer, and the mark to keep on
 * screen (null for a dragged rectangle).
 */
@Composable
fun SelectionOverlay(
    modifier: Modifier = Modifier,
    onSelect: (Float, Float, SelectionMark?) -> Unit,
) {
    var from by remember { mutableStateOf<Offset?>(null) }
    var to by remember { mutableStateOf<Offset?>(null) }
    var pressed by remember { mutableStateOf<Offset?>(null) }
    var live by remember { mutableStateOf<SelectionMark?>(null) }
    val select by rememberUpdatedState(onSelect)

    // Grows the mark while the finger stays down.
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val longPress = androidx.compose.ui.platform.LocalViewConfiguration.current.longPressTimeoutMillis
    LaunchedEffect(pressed) {
        val at = pressed ?: return@LaunchedEffect
        var start = -1L
        while (true) {
            withFrameMillis { now ->
                // This callback can run after release, before the effect is cancelled.
                if (pressed == at) {
                    if (start < 0) start = now
                    live = markAt(at, now - start, longPress, density)
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val slop = viewConfiguration.touchSlop
                    val hold = viewConfiguration.longPressTimeoutMillis
                    var dragging = false
                    pressed = down.position
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            // A platform cancel (back swipe, a parent taking over) arrives consumed.
                            if (change.isConsumed) break
                            val held = change.uptimeMillis - down.uptimeMillis
                            // Only a finger that moves before the circle starts growing draws a rectangle.
                            if (!dragging && held < hold && (change.position - down.position).getDistance() > slop) {
                                dragging = true
                                pressed = null
                                live = null
                                from = down.position
                            }
                            if (dragging) to = change.position
                            change.consume()
                            if (!change.pressed) {
                                if (dragging) {
                                    val point = selectionPoint(down.position, change.position)
                                    select(point.x, point.y, null)
                                } else {
                                    val mark = markAt(down.position, held, hold, this@pointerInput.density)
                                    select(mark.x, mark.y, mark)
                                }
                                break
                            }
                        }
                    } finally {
                        pressed = null
                        live = null
                        from = null
                        to = null
                    }
                }
            }
    ) {
        live?.let { SelectionMarkLayer(it) }
        val a = from
        val b = to
        if (a != null && b != null) {
            val march by rememberMarch()
            Canvas(Modifier.fillMaxSize()) {
                val r = selectionRect(a, b)
                drawRect(
                    color = Color.White,
                    topLeft = r.topLeft,
                    size = Size(r.width, r.height),
                    style = marchingStroke(march),
                    blendMode = BlendMode.Difference,
                )
            }
        }
    }
}

private fun markAt(at: Offset, heldMillis: Long, longPressMillis: Long, density: Float): SelectionMark {
    val radiusDp = markRadiusDp(heldMillis, longPressMillis)
    return SelectionMark(at.x, at.y, radiusDp * density, radiusDp, held = heldMillis > longPressMillis)
}

/** Draws [mark]: a solid inverted dot for a tap, a marching dotted circle once held. Takes no input. */
@Composable
fun SelectionMarkLayer(mark: SelectionMark, modifier: Modifier = Modifier) {
    // Composed only for a held circle, so a resting dot animates nothing.
    val march = if (mark.held) rememberMarch() else null
    Canvas(modifier.fillMaxSize()) {
        drawCircle(
            color = Color.White,
            radius = mark.radius,
            center = Offset(mark.x, mark.y),
            style = march?.let { marchingStroke(it.value) } ?: Fill,
            blendMode = BlendMode.Difference,
        )
    }
}

/** 0 to 1, one dot's advance. Composed only where an outline is on screen. */
@Composable
private fun rememberMarch() = rememberInfiniteTransition().animateFloat(
    initialValue = 0f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(tween(MARCH_MILLIS, easing = LinearEasing), RepeatMode.Restart),
)

private fun DrawScope.marchingStroke(march: Float): Stroke {
    val width = OUTLINE_WIDTH.toPx()
    val intervals = dottedIntervals(width)
    return Stroke(
        width = width,
        cap = StrokeCap.Round,
        pathEffect = PathEffect.dashPathEffect(intervals, -march * intervals.sum()),
    )
}
