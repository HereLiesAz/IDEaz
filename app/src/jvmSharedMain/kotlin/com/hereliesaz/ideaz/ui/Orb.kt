package com.hereliesaz.ideaz.ui

import androidx.compose.ui.draw.alpha
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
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
                OrbPanel(state, actions, onAction)
                OrbFace(
                    state, rtl, currentBounds,
                    onToggle = {
                        // With Prompt on offer a tap goes straight to typing: the orb is the input.
                        // A lone button needs no menu: the tap does what it would do.
                        when {
                            state.expanded -> state.toggle()
                            OrbAction.Prompt in actions -> onAction(OrbAction.Prompt)
                            actions.size == 1 -> onAction(actions.single())
                            else -> state.toggle()
                        }
                    },
                    // A long press opens Prompt with files (attachments) when Prompt is on offer.
                    onLongPress = if (OrbAction.Prompt in actions) {
                        { onAction(OrbAction.PromptWithFiles) }
                    } else null,
                    onSubmitPrompt = onSubmitPrompt,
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
            // Closed it is the circle; with the prompt open it grows leftward into the input box.
            val faceW = if (state.promptOpen) {
                minOf(panelMaxWidthPx, layoutConstraints.maxWidth - 2 * bounds.marginPx.toInt()).coerceAtLeast(orbPx)
            } else orbPx
            val face = measurables[1].measure(Constraints.fixed(faceW, orbPx))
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
                val faceX = (position.x + bounds.orbPx - faceW).coerceAtLeast(bounds.marginPx)
                face.placeRelative(faceX.roundToInt(), position.y.roundToInt())
            }
        }
    }
}

/**
 * The orb itself: two dots (the app's mark), draggable; a tap opens the panel (or the input), a double tap does the same while the orb is faded, a long press opens Prompt with files. With the prompt open it
 * is a pill holding the text input, the dots (or Send, once there is text) at its end: the same spot
 * the circle occupied.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OrbFace(
    state: OrbState,
    rtl: androidx.compose.runtime.State<Boolean>,
    currentBounds: androidx.compose.runtime.State<OrbBounds>,
    onToggle: () -> Unit,
    onLongPress: (() -> Unit)?,
    onSubmitPrompt: (String) -> Unit,
) {
    val orbColor = MaterialTheme.colorScheme.background
    val rimColor = MaterialTheme.colorScheme.onBackground
    if (state.promptOpen) {
        OrbPromptPill(orbColor, rimColor, onClose = state::collapse, onSubmit = onSubmitPrompt)
        return
    }
    val toggle = rememberUpdatedState(onToggle)
    val alpha by animateFloatAsState(if (state.faded) ORB_FADED_ALPHA else 1f, label = "orbFade")
    Box(
        Modifier
            .size(ORB_SIZE)
            .alpha(alpha)
            .clip(CircleShape)
            .background(orbColor)
            .border(2.dp, rimColor, CircleShape)
            .pointerInput(state) {
                detectDragGestures { change, drag ->
                    change.consume()
                    state.dragBy(drag.toLayoutDelta(rtl.value), currentBounds.value)
                }
            }
            // Only a faded orb listens for a double tap, so a solid orb's taps never wait for one.
            .pointerInput(state, state.faded) {
                if (state.faded) detectTapGestures(onDoubleTap = { if (state.doubleTapOpens()) toggle.value() })
            }
            .combinedClickable(
                onClickLabel = if (state.expanded) "Close actions" else "Open actions",
                onLongClickLabel = if (onLongPress != null) OrbAction.PromptWithFiles.label else null,
                role = Role.Button,
                onClick = { if (!state.faded) onToggle() },
                onLongClick = onLongPress?.let { long -> { if (!state.faded) long() } },
            ),
        contentAlignment = Alignment.Center,
    ) { OrbDots(rimColor) }
}

/** How visible the orb is while the user works in the app beneath it. */
internal const val ORB_FADED_ALPHA = 0.3f

@Composable
private fun OrbDots(color: Color) {
    Canvas(Modifier.size(ORB_SIZE)) {
        val r = size.minDimension * 0.08f
        val dx = size.width * 0.14f
        val c = Offset(size.width / 2, size.height / 2)
        drawCircle(color, r, Offset(c.x - dx, c.y))
        drawCircle(color, r, Offset(c.x + dx, c.y))
    }
}

/** The orb opened into a chat input. Enter sends where the keyboard has a Send key; the end button also sends. */
@Composable
private fun OrbPromptPill(orbColor: Color, rimColor: Color, onClose: () -> Unit, onSubmit: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val submit = {
        val trimmed = text.trim()
        if (trimmed.isNotEmpty()) {
            onSubmit(trimmed)
            text = ""
        }
    }
    Row(
        Modifier
            .fillMaxSize()
            .clip(CircleShape)
            .background(orbColor)
            .border(2.dp, rimColor, CircleShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(start = 20.dp), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) Text("Prompt", color = MaterialTheme.colorScheme.onSurfaceVariant)
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                maxLines = 1,
                textStyle = TextStyle(color = rimColor, fontSize = MaterialTheme.typography.bodyLarge.fontSize),
                cursorBrush = SolidColor(rimColor),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        Box(
            Modifier
                .size(ORB_SIZE)
                .clip(CircleShape)
                .clickable(
                    onClickLabel = if (text.isBlank()) "Close prompt" else "Send",
                    role = Role.Button,
                    onClick = { if (text.isBlank()) onClose() else submit() },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (text.isBlank()) OrbDots(rimColor)
            else Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = rimColor)
        }
    }
}

/**
 * The buttons, stacked upward from the orb with nothing behind them: each is its own shape, drawn
 * over the app. They line up with the orb's end edge.
 */
@Composable
private fun OrbPanel(state: OrbState, actions: List<OrbAction>, onAction: (OrbAction) -> Unit) {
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
                .verticalScroll(rememberScrollState())
                .padding(end = (ORB_SIZE - ORB_BUTTON_MIN_HEIGHT) / 2),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            actions.forEach { action ->
                val long = action.longPress
                OrbButton(action, onClick = { onAction(action) }, onLongClick = long?.let { { onAction(it) } })
            }
        }
    }
}

/** How an action is drawn when it has an icon: a vector, or the dotted square Select uses. */
private sealed interface OrbGlyph {
    data class Vector(val image: ImageVector) : OrbGlyph
    data object DottedSquare : OrbGlyph
}

private fun OrbAction.glyph(): OrbGlyph = when (this) {
    OrbAction.Select -> OrbGlyph.DottedSquare
    else -> OrbGlyph.Vector(
        when (this) {
            OrbAction.Prompt -> Icons.Filled.Chat
            OrbAction.PromptWithFiles -> Icons.Filled.AttachFile
            OrbAction.StopSelecting, OrbAction.Clear -> Icons.Filled.Close
            OrbAction.Reload -> Icons.Filled.Refresh
            OrbAction.HardReload -> Icons.Filled.RestartAlt
            OrbAction.BackToPreview -> Icons.AutoMirrored.Filled.ArrowBack
            OrbAction.Places -> Icons.Filled.Menu
            OrbAction.PlaceProject -> Icons.Filled.Folder
            OrbAction.PlaceFiles -> Icons.Filled.Description
            OrbAction.PlaceStore -> Icons.Filled.Store
            OrbAction.PlaceSettings -> Icons.Filled.Settings
            OrbAction.Deploy -> Icons.Filled.RocketLaunch
            OrbAction.ApproveReload -> Icons.Filled.Check
            OrbAction.Reject -> Icons.Filled.Block
            OrbAction.Reselect -> Icons.Filled.Autorenew
            OrbAction.GoToKey -> Icons.Filled.VpnKey
            OrbAction.Select -> error("drawn by hand")
        },
    )
}

@Composable
private fun DottedSquare(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val stroke = 2.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius(3.dp.toPx()),
            style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(stroke, stroke * 1.6f))),
        )
    }
}

/**
 * Hero: filled amber. Primary: white outline. Secondary: grey outline (spec, "Visual language").
 * Every button is filled with the background colour, since nothing sits behind it. Every action
 * is a circle with its label as the description. The circle is drawn by hand, because a Material button
 * consumes the press and so cannot also tell the long press Reload needs.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OrbButton(action: OrbAction, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val scheme = MaterialTheme.colorScheme
    val glyph = action.glyph()
    val fill = if (action.emphasis == OrbEmphasis.Hero) railActiveColor() else scheme.background
    val ink = when (action.emphasis) {
        OrbEmphasis.Hero -> Color.Black
        OrbEmphasis.Primary -> scheme.onBackground
        OrbEmphasis.Secondary -> scheme.onSurfaceVariant
    }.let { if (action == OrbAction.Reject) scheme.error else it }
    val rim = when (action.emphasis) {
        OrbEmphasis.Hero -> railActiveColor()
        OrbEmphasis.Primary -> scheme.onBackground
        OrbEmphasis.Secondary -> scheme.outline
    }
    Box(
        Modifier
            .size(ORB_BUTTON_MIN_HEIGHT)
            .clip(CircleShape)
            .background(fill)
            .border(1.dp, rim, CircleShape)
            .semantics { contentDescription = action.label }
            .combinedClickable(
                onClickLabel = action.label,
                onLongClickLabel = action.longPress?.label,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        when (glyph) {
            is OrbGlyph.Vector -> Icon(glyph.image, contentDescription = null, tint = ink)
            OrbGlyph.DottedSquare -> DottedSquare(ink)
        }
    }
}
