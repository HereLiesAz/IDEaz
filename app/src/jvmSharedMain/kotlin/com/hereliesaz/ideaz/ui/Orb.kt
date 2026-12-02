package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** The orb's diameter. */
internal val ORB_SIZE = 56.dp

/** The gap the orb keeps from the layer's edges. */
internal val ORB_MARGIN = 16.dp

/**
 * The orb shell (orb redesign spec, step 4): a draggable circle over the running app that stays
 * above the console sheet and the keyboard. It has no buttons yet; Prompt, Select and the rest
 * arrive in later steps.
 *
 * Floats in a layer that fills its parent and does not handle taps, so only the orb itself catches
 * touches. The bottom clearance is the larger of [sheetClearance] and the keyboard's height, not
 * their sum: the sheet does not ride the keyboard yet (step 6), so the two overlap on screen. The
 * keyboard height is measured from the screen bottom while this layer may sit above the system
 * navigation bar, which can only over-clear. It reads zero where the platform reports no keyboard
 * insets (desktop).
 *
 * Not drawn at full height or when it cannot fit above the sheet: see [OrbBounds.shown].
 *
 * @param state where the user dropped the orb.
 * @param sheetClearance how far up from the bottom edge the console sheet reaches.
 * @param atFullHeight whether the console sheet is at its tallest.
 */
@Composable
internal fun OrbShell(
    state: OrbState,
    sheetClearance: Dp,
    atFullHeight: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val rtl = rememberUpdatedState(LocalLayoutDirection.current == LayoutDirection.Rtl)
    val imePx = WindowInsets.ime.getBottom(density)
    val orbColor = MaterialTheme.colorScheme.background
    val rimColor = MaterialTheme.colorScheme.onBackground

    BoxWithConstraints(modifier.fillMaxSize()) {
        val bounds = with(density) {
            OrbBounds(
                widthPx = constraints.maxWidth.toFloat(),
                heightPx = constraints.maxHeight.toFloat(),
                orbPx = ORB_SIZE.toPx(),
                marginPx = ORB_MARGIN.toPx(),
                bottomClearancePx = maxOf(sheetClearance.toPx(), imePx.toFloat()),
            )
        }
        // The drag handler outlives a recomposition; it must see the bounds of the moment, not the
        // ones it was created with.
        if (!bounds.shown(atFullHeight)) return@BoxWithConstraints
        val currentBounds = rememberUpdatedState(bounds)
        val position = state.position(bounds)

        Box(
            Modifier
                .offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }
                .size(ORB_SIZE)
                .clip(CircleShape)
                .background(orbColor)
                .border(2.dp, rimColor, CircleShape)
                .pointerInput(state) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        state.dragBy(drag.toLayoutDelta(rtl.value), currentBounds.value)
                    }
                }
        )
    }
}
