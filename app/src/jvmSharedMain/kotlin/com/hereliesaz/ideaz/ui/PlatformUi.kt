package com.hereliesaz.ideaz.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.hereliesaz.ideaz.ai.ChatPart
import com.hereliesaz.ideaz.platform.PlatformServices
import java.io.File

/*
 * The UI seams: every place the shared screens need something only one target can draw
 * or launch. Android actuals wrap the code that used to sit inline in the screens
 * (WebView, Sora editor, ActivityResult launchers, the Gemini-bridge permission rows);
 * desktop actuals use JCEF, a BasicTextField, JFileChooser, or nothing.
 */

/** The host services, provided at the root of the composition. */
val LocalPlatform = staticCompositionLocalOf<PlatformServices> { error("LocalPlatform not provided") }

/** The live project preview. Same contract as the Android `WebProjectHost`. */
@Composable
expect fun PreviewHost(
    url: String,
    projectDir: File?,
    reloadTrigger: Long,
    hardReloadTrigger: Long,
    selectMode: Boolean,
    onElementContext: (String) -> Unit,
    modifier: Modifier,
)

/** A source editor bound to [text]; [onTextChange] fires on every edit. */
@Composable
expect fun CodeEditorView(text: String, fileExtension: String, onTextChange: (String) -> Unit, modifier: Modifier)

/** A dynamic (wallpaper) colour scheme where the platform has one, else null. */
@Composable
expect fun platformDynamicColorScheme(darkTheme: Boolean): ColorScheme?

/** True when the window is wider than tall. */
@Composable
expect fun isLandscape(): Boolean

/** The window height in dp. */
@Composable
expect fun screenHeightDp(): Int

/** Percent-encodes [value] for use as one navigation route segment. */
expect fun encodeRouteArg(value: String): String

/** Google AI Mode's one-time "is it available here?" check. Android only. */
@Composable
expect fun GoogleAiModeCheckDialog()

/** Settings rows for permissions only Android has (overlay, accessibility, notifications). */
@Composable
expect fun PlatformPermissionSettings()

/** Starts a system picker; the result arrives through the callback given when it was remembered. */
fun interface PickerLauncher<I> {
    fun launch(input: I)
}

/** Pick one file of MIME type `input` to read. */
@Composable
expect fun rememberGetContentLauncher(onResult: (String?) -> Unit): PickerLauncher<String>

/** Pick one existing document of any of the `input` MIME types. */
@Composable
expect fun rememberOpenDocumentLauncher(onResult: (String?) -> Unit): PickerLauncher<Array<String>>

/** Choose where to save a new [mimeType] document; `input` is the suggested name. */
@Composable
expect fun rememberCreateDocumentLauncher(mimeType: String, onResult: (String?) -> Unit): PickerLauncher<String>

/** Pick a folder. */
@Composable
expect fun rememberOpenDocumentTreeLauncher(onResult: (String?) -> Unit): PickerLauncher<String?>

/** What prompt attachments turned into once sent. */
data class ResolvedAttachments(
    val annotationLines: List<String> = emptyList(),
    val referenceParts: List<ChatPart> = emptyList(),
    val warnings: List<String> = emptyList(),
)

/** The attachments a prompt box is holding. Android picks files through SAF; desktop has none yet. */
interface PromptAttachments {
    val isEmpty: Boolean
    suspend fun resolve(projectDir: File): ResolvedAttachments
    fun clear()

    @Composable
    fun Row(providerSupportsImages: Boolean, modifier: Modifier)
}

@Composable
expect fun rememberPromptAttachments(): PromptAttachments
