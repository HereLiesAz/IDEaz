package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/** How an [IdeButton] is drawn. */
enum class IdeButtonShape {
    /** Icon only, no outline. */
    NONE,

    /** Icon inside an outlined circle: the orb's Primary button, so a screen's buttons match it. */
    RECTANGLE,
}

/** Every button is at least this big: the touch-target minimum. */
private val IDE_CONTROL_MIN_SIZE = 48.dp

/**
 * An icon button. There is no visible label: [text] is the accessibility description and the tooltip, and
 * (through [ideIconFor]) picks the icon unless [icon] is given. Labels that destroy something
 * ([ideIsDestructive]) are drawn in the error colour.
 *
 * @param isLoading swaps the icon for a spinner and ignores taps while true.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdeButton(
    onClick: () -> Unit,
    text: String,
    modifier: Modifier = Modifier,
    shape: IdeButtonShape = IdeButtonShape.RECTANGLE,
    enabled: Boolean = true,
    isLoading: Boolean = false,
    icon: ImageVector = ideIconFor(text),
) {
    val tint = if (ideIsDestructive(text)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val colors = IconButtonDefaults.iconButtonColors(contentColor = tint)
    val box = Modifier
        .sizeIn(minWidth = IDE_CONTROL_MIN_SIZE, minHeight = IDE_CONTROL_MIN_SIZE)
        .semantics { contentDescription = text }
    val live = enabled && !isLoading
    val busy = if (isLoading) Modifier.semantics { stateDescription = "Working" } else Modifier
    val glyph: @Composable () -> Unit = {
        if (isLoading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else Icon(icon, contentDescription = null)
    }
    TooltipBox(
        modifier = modifier,
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(text) } },
        state = rememberTooltipState(),
    ) {
        when (shape) {
            IdeButtonShape.NONE -> IconButton(onClick = onClick, modifier = box.then(busy), enabled = live, colors = colors, content = glyph)
            IdeButtonShape.RECTANGLE -> OutlinedIconButton(
                onClick = onClick,
                modifier = box.then(busy),
                enabled = live,
                shape = CircleShape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onBackground),
                colors = colors,
                content = glyph,
            )
        }
    }
}

/**
 * A text field with an optional submit button: no box, only a line beneath it.
 *
 * Given a [value] it is controlled: the caller owns the text, and [onSubmit] only reports it. Without
 * one the field keeps its own text and clears it after a submit, which is what a chat input wants.
 * [canSubmit] decides whether the current text may be submitted, for both the button and the Send key;
 * by default a blank value may not (a credential field passes `{ true }`: blank means "remove"; a prompt
 * with attachments passes one that also looks at them).
 * Submitting is the keyboard's Send key or the icon button for [submitLabel], when there is one.
 *
 * @param secret hides the text (a password or key).
 */
@Composable
fun IdeTextBox(
    hint: String,
    onSubmit: (String) -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    onValueChange: ((String) -> Unit)? = null,
    enabled: Boolean = true,
    secret: Boolean = false,
    isError: Boolean = false,
    leadingIcon: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    submitLabel: String? = null,
    canSubmit: (String) -> Boolean = { it.isNotBlank() },
) {
    var own by remember { mutableStateOf("") }
    val text = value ?: own
    val change = { next: String -> if (value == null) own = next else onValueChange?.invoke(next); Unit }
    val submittable = canSubmit(text)
    val submit = {
        if (submittable) {
            onSubmit(text)
            if (value == null) own = ""
        }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        TextField(
            value = text,
            onValueChange = change,
            placeholder = { Text(hint) },
            leadingIcon = leadingIcon,
            enabled = enabled,
            isError = isError,
            singleLine = secret,
            maxLines = if (secret) 1 else 4,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = keyboardOptions.copy(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { submit() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                errorContainerColor = Color.Transparent,
            ),
            modifier = Modifier.weight(1f),
        )
        if (submitLabel != null) {
            IdeButton(onClick = submit, text = submitLabel, shape = IdeButtonShape.NONE, enabled = enabled && submittable)
        }
    }
}

/**
 * The app's dialog, drawn like the orb: the background colour, a 2dp rim, no tonal elevation, and
 * [IdeButton]s (icon only, labelled for accessibility) for its actions. A drop-in for the Material
 * `AlertDialog` it replaces, with the same parameter names, so a call site changes only its name.
 *
 * @param onDismissRequest the user tapped outside it or pressed back.
 * @param title the heading, marked as one for screen readers.
 * @param text the body; scrolls when it is taller than the screen.
 * @param confirmButton the main action, shown last.
 * @param dismissButton the other action, shown before it.
 */
@Composable
fun IdeDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    text: (@Composable () -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    Dialog(onDismissRequest = onDismissRequest) {
        val rim = MaterialTheme.colorScheme.onBackground
        Column(
            modifier
                .widthIn(max = 360.dp)
                .background(MaterialTheme.colorScheme.background, RoundedCornerShape(24.dp))
                .border(2.dp, rim, RoundedCornerShape(24.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.semantics { heading() }) { title() }
            if (text != null) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { text() }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                dismissButton?.invoke()
                confirmButton()
            }
        }
    }
}

/**
 * A pick-one field that looks like [IdeTextBox]: no box, a line beneath, the chosen option's text and
 * an arrow. Tapping it opens a menu of [options]; choosing one calls [onSelected] and closes the menu.
 * The caller owns the selection, as with a controlled text field.
 *
 * @param label names the field; it floats above the chosen text.
 * @param selectedText what to show for the current choice.
 * @param optionText the menu's text for an option.
 * @param supportingText a line of help under the field.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> IdeDropdown(
    label: String,
    selectedText: String,
    options: List<T>,
    optionText: (T) -> String,
    onSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        TextField(
            value = selectedText,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            supportingText = supportingText?.let { { Text(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                errorContainerColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionText(option)) },
                    onClick = {
                        onSelected(option)
                        expanded = false
                    },
                )
            }
        }
    }
}
