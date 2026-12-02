package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/** How an [IdeButton] is drawn. */
enum class IdeButtonShape {
    /** Label only, no outline. */
    NONE,

    /** Outlined rectangle. */
    RECTANGLE,
}

/** Every button is at least this tall: the touch-target minimum. */
private val IDE_CONTROL_MIN_HEIGHT = 48.dp

/**
 * A text button.
 *
 * @param isLoading shows a spinner beside the label and ignores taps while true.
 */
@Composable
fun IdeButton(
    onClick: () -> Unit,
    text: String,
    modifier: Modifier = Modifier,
    shape: IdeButtonShape = IdeButtonShape.RECTANGLE,
    enabled: Boolean = true,
    isLoading: Boolean = false,
) {
    val content: @Composable RowScope.() -> Unit = {
        if (isLoading) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(text)
    }
    val box = modifier.heightIn(min = IDE_CONTROL_MIN_HEIGHT)
    val live = enabled && !isLoading
    when (shape) {
        IdeButtonShape.NONE -> TextButton(onClick = onClick, modifier = box, enabled = live, content = content)
        IdeButtonShape.RECTANGLE -> OutlinedButton(
            onClick = onClick,
            modifier = box,
            enabled = live,
            shape = RoundedCornerShape(4.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            content = content,
        )
    }
}

/**
 * A text field with an optional submit button.
 *
 * Given a [value] it is controlled: the caller owns the text, and [onSubmit] only reports it. Without
 * one the field keeps its own text and clears it after a submit, which is what a chat input wants.
 * [canSubmit] decides whether the current text may be submitted, for both the button and the Send key;
 * by default a blank value may not (a credential field passes `{ true }`: blank means "remove"; a prompt
 * with attachments passes one that also looks at them).
 * Submitting is the keyboard's Send key or the [submitButtonContent] button, when there is one.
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
    submitButtonContent: (@Composable () -> Unit)? = null,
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
        OutlinedTextField(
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
            modifier = Modifier.weight(1f),
        )
        if (submitButtonContent != null) {
            TextButton(onClick = submit, enabled = enabled && submittable) { submitButtonContent() }
        }
    }
}
