package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import java.io.File
import java.net.URLEncoder
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

/** A plain monospace text area. No highlighting: Sora is an Android View. */
@Composable
actual fun CodeEditorView(text: String, fileExtension: String, onTextChange: (String) -> Unit, modifier: Modifier) {
    BasicTextField(
        value = text,
        onValueChange = onTextChange,
        modifier = modifier,
        textStyle = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onBackground,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
    )
}

@Composable
actual fun platformDynamicColorScheme(darkTheme: Boolean): ColorScheme? = null

@Composable
actual fun isLandscape(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    return size.width > size.height
}

@Composable
actual fun screenHeightDp(): Int {
    val px = LocalWindowInfo.current.containerSize.height
    return with(LocalDensity.current) { px.toDp().value.toInt() }
}

// URLEncoder writes a space as "+"; the route decoder wants "%20".
actual fun encodeRouteArg(value: String): String = URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

/** Google AI Mode reads Google Search in a hidden WebView; desktop has none, so there is nothing to check. */
@Composable
actual fun GoogleAiModeCheckDialog() = Unit

/** Desktop has no runtime permissions to show. */
@Composable
actual fun PlatformPermissionSettings() = Unit

private fun chooser(title: String) = JFileChooser(System.getProperty("user.home")).apply { dialogTitle = title }

private fun extensionFor(mime: String): String? = when (mime) {
    "application/zip" -> "zip"
    "text/plain" -> "txt"
    else -> null
}

@Composable
actual fun rememberGetContentLauncher(onResult: (String?) -> Unit): PickerLauncher<String> = remember(onResult) {
    PickerLauncher { _ ->
        val c = chooser("Open")
        onResult(if (c.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) c.selectedFile.absolutePath else null)
    }
}

@Composable
actual fun rememberOpenDocumentLauncher(onResult: (String?) -> Unit): PickerLauncher<Array<String>> = remember(onResult) {
    PickerLauncher { mimes ->
        val c = chooser("Open")
        mimes.mapNotNull(::extensionFor).takeIf { it.isNotEmpty() }?.let {
            c.fileFilter = FileNameExtensionFilter(it.joinToString(), *it.toTypedArray())
        }
        onResult(if (c.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) c.selectedFile.absolutePath else null)
    }
}

@Composable
actual fun rememberCreateDocumentLauncher(mimeType: String, onResult: (String?) -> Unit): PickerLauncher<String> = remember(mimeType, onResult) {
    PickerLauncher { suggested ->
        val c = chooser("Save")
        c.selectedFile = File(System.getProperty("user.home"), suggested)
        onResult(if (c.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) c.selectedFile.absolutePath else null)
    }
}

@Composable
actual fun rememberOpenDocumentTreeLauncher(onResult: (String?) -> Unit): PickerLauncher<String?> = remember(onResult) {
    PickerLauncher { _ ->
        val c = chooser("Choose a project folder").apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
        onResult(if (c.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) c.selectedFile.absolutePath else null)
    }
}

/** No attachment picker on desktop yet: prompts are text only. */
@Composable
actual fun rememberPromptAttachments(): PromptAttachments = remember {
    object : PromptAttachments {
        override val isEmpty: Boolean = true
        override suspend fun resolve(projectDir: File) = ResolvedAttachments()
        override fun clear() = Unit
        @Composable
        override fun Row(providerSupportsImages: Boolean, modifier: Modifier) = Unit
    }
}
