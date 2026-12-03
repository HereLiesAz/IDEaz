package com.hereliesaz.ideaz.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How tall the console sheet is. */
enum class IdeSheetDetent {
    /** Only the handle, at the very bottom of the screen: out of the way. */
    HIDDEN,

    /** A handle and one status line, with what needs the person. */
    PEEK,

    /** Half the screen: the AI, Git and Log tabs. */
    HALF,

    /** Nearly the whole screen. The orb is not drawn. */
    FULL,
}

/** Where the sheet is, and how to move it. */
class IdeSheetController(initial: IdeSheetDetent = IdeSheetDetent.PEEK) {
    private val state = MutableStateFlow(initial)

    /** The current detent. */
    val detentFlow: StateFlow<IdeSheetDetent> = state.asStateFlow()

    /** Go to [detent]. */
    fun snapTo(detent: IdeSheetDetent) {
        state.value = detent
    }

    /** One detent taller; stays at [IdeSheetDetent.FULL]. */
    fun expand() = snapTo(
        when (state.value) {
            IdeSheetDetent.HIDDEN -> IdeSheetDetent.PEEK
            IdeSheetDetent.PEEK -> IdeSheetDetent.HALF
            else -> IdeSheetDetent.FULL
        }
    )

    /** One detent shorter; stays at [IdeSheetDetent.HIDDEN]. */
    fun collapse() = snapTo(
        when (state.value) {
            IdeSheetDetent.FULL -> IdeSheetDetent.HALF
            IdeSheetDetent.HALF -> IdeSheetDetent.PEEK
            else -> IdeSheetDetent.HIDDEN
        }
    )
}

@Composable
fun rememberIdeSheetController(): IdeSheetController = remember { IdeSheetController() }

/** The handle's own height, and all that is left of a hidden sheet. */
internal val SHEET_HANDLE_HEIGHT = 24.dp

/** The peeking sheet: a handle, a status line and a chip. */
internal val SHEET_PEEK_HEIGHT = 76.dp

/**
 * How far up from the content area's bottom edge the sheet reaches at [detent], not counting the
 * bottom inset ([rememberBottomInset]). The Offer and the orb sit above this.
 */
internal fun sheetClearance(detent: IdeSheetDetent, screenHeight: Dp): Dp = when (detent) {
    IdeSheetDetent.HIDDEN -> SHEET_HANDLE_HEIGHT
    IdeSheetDetent.PEEK -> SHEET_PEEK_HEIGHT
    IdeSheetDetent.HALF -> screenHeight * 0.5f
    IdeSheetDetent.FULL -> screenHeight * 0.9f
}

/**
 * The larger of the keyboard's height and the system navigation bar's: the sheet's bottom edge rides
 * whichever is taller, so its last row (the prompt input) is never under either.
 */
@Composable
fun rememberBottomInset(): Dp {
    val density = LocalDensity.current
    val px = WindowInsets.ime.union(WindowInsets.navigationBars).getBottom(density)
    return with(density) { px.toDp() }
}

/** Movement past this, in dp, on the handle moves the sheet one detent. */
private val SHEET_DRAG_THRESHOLD = 40.dp

/**
 * The console sheet: anchored to the bottom, reaching the bottom of the window, its bottom edge
 * riding the keyboard. A tap on the handle moves it between peek and half; a vertical drag on
 * it moves it one detent.
 *
 * @param content what the sheet shows at the current detent, inside the sheet's own column.
 */
@Composable
fun BoxScope.IdeSheetHost(
    controller: IdeSheetController,
    screenHeight: Dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.(IdeSheetDetent) -> Unit,
) {
    val detent by controller.detentFlow.collectAsState()
    val inset = rememberBottomInset()
    val height by animateDpAsState(sheetClearance(detent, screenHeight) + inset, label = "sheetHeight")
    val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val currentController = rememberUpdatedState(controller)
    Surface(
        modifier = modifier.align(Alignment.BottomCenter).fillMaxWidth().height(height),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Column(Modifier.padding(bottom = inset)) {
            SheetHandle(
                expanded = detent > IdeSheetDetent.PEEK,
                onTap = {
                    if (currentController.value.detentFlow.value <= IdeSheetDetent.PEEK) {
                        currentController.value.expand()
                    } else currentController.value.collapse()
                },
                onDrag = { up -> if (up) currentController.value.expand() else currentController.value.collapse() },
            )
            content(detent)
        }
    }
}

@Composable
private fun SheetHandle(expanded: Boolean, onTap: () -> Unit, onDrag: (up: Boolean) -> Unit) {
    val threshold = with(LocalDensity.current) { SHEET_DRAG_THRESHOLD.toPx() }
    Box(
        Modifier
            .fillMaxWidth()
            .height(SHEET_HANDLE_HEIGHT)
            .pointerInput(threshold) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        if (total <= -threshold) onDrag(true) else if (total >= threshold) onDrag(false)
                    },
                    onVerticalDrag = { change, amount ->
                        change.consume()
                        total += amount
                    },
                )
            }
            .clickable(
                onClickLabel = if (expanded) "Collapse console" else "Expand console",
                role = Role.Button,
                onClick = onTap,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .width(36.dp)
                .height(4.dp)
                .background(MaterialTheme.colorScheme.outline, CircleShape)
        )
    }
}
