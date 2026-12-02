package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.hereliesaz.ideaz.ui.theme.railActiveColor
import compose.conveyance.LocalConveyGrammar
import kotlin.math.roundToInt

/** The orb's diameter. */
internal val ORB_SIZE = 56.dp

/** The gap the orb keeps from the layer's edges. */
internal val ORB_MARGIN = 16.dp

/** The gap between the orb and its panel. */
private val ORB_PANEL_GAP = 8.dp

/** How far below its resting place the panel starts when it opens. */
private val ORB_PANEL_RISE = 12.dp

/** The widest the panel gets. */
private val ORB_PANEL_MAX_WIDTH = 280.dp

/** Every button is at least this tall: the touch-target minimum. */
private val ORB_BUTTON_MIN_HEIGHT = 48.dp

/**
 * The orb (orb redesign spec, steps 4-5): a draggable circle over the running app that stays above
 * the console sheet and the keyboard. Tapping it opens a panel of [actions]; with none, it is not
 * drawn.
 *
 * Floats in a layer that fills its parent and does not handle taps, so only the orb and its panel
 * catch touches. [sheetClearance] already includes the keyboard: the sheet's bottom edge rides it, so
 * the orb clears the sheet and the keyboard together. Positions are start-relative (`placeRelative`),
 * so a right-to-left layout mirrors them, and drags are flipped to match ([toLayoutDelta]).
 *
 * Not drawn at full height or when it cannot fit above the sheet: see [OrbBounds.shown].
 *
 * @param state where the user dropped the orb, and whether its panel is open.
 * @param sheetClearance how far up from the bottom edge the console sheet reaches, with the keyboard and system bar under it.
 * @param atFullHeight whether the console sheet is at its tallest.
 * @param actions the buttons to offer, Hero first; see [orbActions].
 * @param onAction a button was tapped.
 * @param onSubmitPrompt the prompt input was submitted with this non-blank text.
 */
@Composable
internal fun OrbShell(
    state: OrbState,
    sheetClearance: Dp,
    atFullHeight: Boolean,
    actions: List<OrbAction>,
    onAction: (OrbAction) -> Unit,
    onSubmitPrompt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val rtl = rememberUpdatedState(LocalLayoutDirection.current == LayoutDirection.Rtl)

    BoxWithConstraints(modifier.fillMaxSize()) {
        val bounds = with(density) {
            OrbBounds(
                widthPx = constraints.maxWidth.toFloat(),
                heightPx = constraints.maxHeight.toFloat(),
                orbPx = ORB_SIZE.toPx(),
                marginPx = ORB_MARGIN.toPx(),
                bottomClearancePx = sheetClearance.toPx(),
            )
        }
        if (actions.isEmpty() || !bounds.shown(atFullHeight)) return@BoxWithConstraints
        // The drag handler outlives a recomposition; it must see the bounds of the moment, not the
        // ones it was created with.
        val currentBounds = rememberUpdatedState(bounds)
        val position = state.position(bounds)
        val gapPx = with(density) { ORB_PANEL_GAP.toPx() }
        val panelMaxWidthPx = with(density) { ORB_PANEL_MAX_WIDTH.roundToPx() }
        val orbPx = with(density) { ORB_SIZE.roundToPx() }

        Layout(
            content = {
                // Always emits a node, empty when closed: the measure block below counts on two children.
                OrbPanel(state, actions, onAction, onSubmitPrompt)
                OrbFace(
                    state, rtl, currentBounds,
                    onLongPress = if (OrbAction.Prompt in actions) {
                        { onAction(OrbAction.PromptWithFiles) }
                    } else null,
                )
            },
            modifier = Modifier.fillMaxSize(),
        ) { measurables, layoutConstraints ->
            val panel = measurables[0].measure(
                Constraints(
                    maxWidth = minOf(layoutConstraints.maxWidth, panelMaxWidthPx),
                    maxHeight = panelMaxHeight(
                        bounds.heightPx, bounds.bottomClearancePx, bounds.marginPx,
                    ).toInt().coerceAtMost(layoutConstraints.maxHeight),
                )
            )
            val face = measurables[1].measure(Constraints.fixed(orbPx, orbPx))
            layout(layoutConstraints.maxWidth, layoutConstraints.maxHeight) {
                val panelAt = panelOrigin(
                    orb = position,
                    orbPx = bounds.orbPx,
                    panelW = panel.width.toFloat(),
                    panelH = panel.height.toFloat(),
                    areaW = bounds.widthPx,
                    bottomLimit = bounds.heightPx - bounds.bottomClearancePx,
                    gapPx = gapPx,
                    marginPx = bounds.marginPx,
                )
                panel.placeRelative(panelAt.x.roundToInt(), panelAt.y.roundToInt())
                face.placeRelative(position.x.roundToInt(), position.y.roundToInt())
            }
        }
    }
}

/** The circle itself: two dots (the app's mark), draggable; a tap toggles the panel, a long press (when Prompt is on offer) opens Prompt with files. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OrbFace(
    state: OrbState,
    rtl: androidx.compose.runtime.State<Boolean>,
    currentBounds: androidx.compose.runtime.State<OrbBounds>,
    onLongPress: (() -> Unit)?,
) {
    val orbColor = MaterialTheme.colorScheme.background
    val rimColor = MaterialTheme.colorScheme.onBackground
    Box(
        Modifier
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
            .combinedClickable(
                onClickLabel = if (state.expanded) "Close actions" else "Open actions",
                onLongClickLabel = if (onLongPress != null) OrbAction.PromptWithFiles.label else null,
                role = Role.Button,
                onClick = state::toggle,
                onLongClick = onLongPress,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(ORB_SIZE)) {
            val r = size.minDimension * 0.08f
            val dx = size.width * 0.14f
            val c = Offset(size.width / 2, size.height / 2)
            drawCircle(rimColor, r, Offset(c.x - dx, c.y))
            drawCircle(rimColor, r, Offset(c.x + dx, c.y))
        }
    }
}

/** The panel: the prompt input when asked for, then one button per action. */
@Composable
private fun OrbPanel(
    state: OrbState,
    actions: List<OrbAction>,
    onAction: (OrbAction) -> Unit,
    onSubmitPrompt: (String) -> Unit,
) {
    Box {
        if (!state.expanded) return@Box
        // The panel is content that came to the user (they did not navigate): the grammar's "reveal".
        val reveal = remember { Animatable(0f) }
        val grammar = LocalConveyGrammar.current
        val riseDp = with(LocalDensity.current) { ORB_PANEL_RISE.toPx() }
        LaunchedEffect(Unit) { reveal.animateTo(1f, grammar["reveal"]) }
        Column(
            Modifier
                .graphicsLayer {
                    alpha = reveal.value.coerceIn(0f, 1f)
                    translationY = (1f - reveal.value) * riseDp
                }
                .background(MaterialTheme.colorScheme.background, RoundedCornerShape(16.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        ) {
            if (state.promptOpen) OrbPromptField(onSubmitPrompt)
            actions.forEach { action ->
                val long = action.longPress
                OrbButton(action, onClick = { onAction(action) }, onLongClick = long?.let { { onAction(it) } })
            }
        }
    }
}

@Composable
private fun OrbPromptField(onSubmit: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Enter is a newline in a multiline field, so a keyboard without an IME Send key (desktop, a
    // hardware keyboard) needs the explicit button.
    val submit = {
        val trimmed = text.trim()
        if (trimmed.isNotEmpty()) {
            onSubmit(trimmed)
            text = ""
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text("Prompt") },
        maxLines = 4,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { submit() }),
        modifier = Modifier.width(240.dp).focusRequester(focus),
    )
    OutlinedButton(
        onClick = submit,
        enabled = text.isNotBlank(),
        modifier = Modifier.heightIn(min = ORB_BUTTON_MIN_HEIGHT).width(240.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onBackground),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onBackground),
    ) { Text("Send") }
}

/**
 * Hero: filled amber. Primary: white outline. Secondary: grey outline (spec, "Visual language").
 * A button with a [OrbAction.longPress] is drawn by hand: a Material button consumes the press, so
 * it cannot also tell a long press.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OrbButton(action: OrbAction, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    if (onLongClick != null) {
        val shape = RoundedCornerShape(50)
        Box(
            Modifier
                .heightIn(min = ORB_BUTTON_MIN_HEIGHT).width(240.dp)
                .clip(shape)
                .border(1.dp, MaterialTheme.colorScheme.outline, shape)
                .combinedClickable(
                    onClickLabel = action.label,
                    onLongClickLabel = action.longPress?.label,
                    role = Role.Button,
                    onClick = onClick,
                    onLongClick = onLongClick,
                ),
            contentAlignment = Alignment.Center,
        ) { Text(action.label, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    val modifier = Modifier.heightIn(min = ORB_BUTTON_MIN_HEIGHT).width(240.dp)
    when (action.emphasis) {
        OrbEmphasis.Hero -> Button(
            onClick = onClick,
            modifier = modifier,
            colors = ButtonDefaults.buttonColors(containerColor = railActiveColor(), contentColor = Color.Black),
        ) { Text(action.label) }

        OrbEmphasis.Primary -> OutlinedButton(
            onClick = onClick,
            modifier = modifier,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onBackground),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onBackground),
        ) { Text(action.label) }

        OrbEmphasis.Secondary -> OutlinedButton(
            onClick = onClick,
            modifier = modifier,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        ) { Text(action.label) }
    }
}
