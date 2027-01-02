package com.hereliesaz.ideaz.ui

import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.hereliesaz.ideaz.ai.AttachmentResolver
import com.hereliesaz.ideaz.ui.editor.EditorSetup
import com.hereliesaz.ideaz.ui.web.WebProjectHost
import com.hereliesaz.ideaz.ui.widget.Attachment
import com.hereliesaz.ideaz.ui.widget.PromptInputAttachmentRow
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.widget.CodeEditor
import java.io.File

@Composable
actual fun PreviewHost(
    url: String,
    projectDir: File?,
    reloadTrigger: Long,
    hardReloadTrigger: Long,
    selectMode: Boolean,
    onElementContext: (String) -> Unit,
    modifier: Modifier,
) = WebProjectHost(
    url = url,
    projectDir = projectDir,
    reloadTrigger = reloadTrigger,
    hardReloadTrigger = hardReloadTrigger,
    selectMode = selectMode,
    onElementContext = onElementContext,
    modifier = modifier,
)

/** Sora with the bundled TextMate grammars. */
@Composable
actual fun CodeEditorView(text: String, fileExtension: String, onTextChange: (String) -> Unit, modifier: Modifier) {
    val currentOnTextChange by rememberUpdatedState(onTextChange)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            EditorSetup.ensureInitialized(context)
            CodeEditor(context).apply {
                setText(text)
                try {
                    // Theme first: tokenizing starts as soon as the language is set.
                    colorScheme = EditorSetup.colorScheme()
                    setEditorLanguage(EditorSetup.createLanguage(fileExtension))
                } catch (e: Exception) {
                    setEditorLanguage(EmptyLanguage())
                }
                subscribeAlways(io.github.rosemoe.sora.event.ContentChangeEvent::class.java) {
                    currentOnTextChange(this.text.toString())
                }
            }
        },
        update = { editor ->
            if (editor.text.toString() != text) {
                editor.setText(text)
            }
        },
        // A TextMate scheme stays registered with the global theme registry until released.
        onRelease = { it.release() }
    )
}

@Composable
actual fun platformDynamicColorScheme(darkTheme: Boolean): ColorScheme? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val context = LocalContext.current
    return if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
}

@Composable
actual fun isLandscape(): Boolean = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

@Composable
actual fun screenHeightDp(): Int = LocalConfiguration.current.screenHeightDp

// Uri.encode is the one that matches how a navigation route argument is decoded:
// URLEncoder writes spaces as "+", which the route decoder leaves as a literal "+".
actual fun encodeRouteArg(value: String): String = Uri.encode(value)

@Composable
actual fun rememberGetContentLauncher(onResult: (String?) -> Unit): PickerLauncher<String> {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? -> onResult(uri?.toString()) }
    return remember(launcher) { PickerLauncher { launcher.launch(it) } }
}

@Composable
actual fun rememberOpenDocumentLauncher(onResult: (String?) -> Unit): PickerLauncher<Array<String>> {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> onResult(uri?.toString()) }
    return remember(launcher) { PickerLauncher { launcher.launch(it) } }
}

@Composable
actual fun rememberCreateDocumentLauncher(mimeType: String, onResult: (String?) -> Unit): PickerLauncher<String> {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mimeType)) { uri: Uri? -> onResult(uri?.toString()) }
    return remember(launcher) { PickerLauncher { launcher.launch(it) } }
}

@Composable
actual fun rememberOpenDocumentTreeLauncher(onResult: (String?) -> Unit): PickerLauncher<String?> {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? -> onResult(uri?.toString()) }
    return remember(launcher) { PickerLauncher { launcher.launch(it?.let(Uri::parse)) } }
}

/** SAF attachments: picked with [PromptInputAttachmentRow], resolved by [AttachmentResolver]. */
@Composable
actual fun rememberPromptAttachments(): PromptAttachments {
    val context = LocalContext.current
    return remember(context) {
        object : PromptAttachments {
            var list by mutableStateOf<List<Attachment>>(emptyList())
            override val isEmpty: Boolean get() = list.isEmpty()

            override suspend fun resolve(projectDir: File): ResolvedAttachments {
                val r = AttachmentResolver.resolve(context, projectDir, list)
                return ResolvedAttachments(r.annotationLines, r.referenceParts, r.warnings)
            }

            override fun clear() { list = emptyList() }

            @Composable
            override fun Row(providerSupportsImages: Boolean, modifier: Modifier) {
                PromptInputAttachmentRow(
                    attachments = list,
                    onAttachmentsChanged = { list = it },
                    providerSupportsImages = providerSupportsImages,
                    modifier = modifier,
                )
            }
        }
    }
}
