package com.hereliesaz.ideaz

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.hereliesaz.ideaz.azphalt.AzphaltStore
import com.hereliesaz.ideaz.platform.DesktopNotices
import com.hereliesaz.ideaz.platform.desktopPlatformServices
import com.hereliesaz.ideaz.ui.MainScreen
import com.hereliesaz.ideaz.ui.MainViewModel
import com.hereliesaz.ideaz.ui.SettingsViewModel
import com.hereliesaz.ideaz.ui.theme.IDEazTheme
import com.hereliesaz.ideaz.ui.web.DesktopBrowser
import kotlinx.coroutines.delay

/**
 * Desktop entry point. `./gradlew :app:run`.
 *
 * Runs the same IDE as the Android app: the ViewModels, screens, AI adapters, JGit
 * and the edit-review machinery are the jvmShared code both targets compile. What
 * differs comes from [desktopPlatformServices] (storage under `~/.ideaz`, an
 * encrypted key file, JFileChooser, the system browser) and the desktop actuals of
 * the UI seams in `ui/PlatformUi.kt` - most visibly the preview, which is an
 * embedded Chromium ([DesktopBrowser]) serving the project the way the Android
 * WebView's asset loader does.
 *
 * The audit's deepest finding was that nothing in this codebase had ever been
 * executed - a release once shipped with every credential save failing, found by
 * reading the code. A desktop window makes "launch it and click the loop"
 * something a developer or a CI job can do in seconds.
 */
fun main() {
    // The preview is a native Chromium window, which Compose cannot draw over. Popups and
    // dialogs (the prompt box, confirmations) are therefore real windows of their own, so
    // they appear above it rather than behind it.
    System.setProperty("compose.layers.type", "WINDOW")
    val platform = desktopPlatformServices()
    AzphaltStore.init(platform.prefs, java.io.File(platform.dirs.filesDir, ".azphalt-models"))
    val settingsViewModel = SettingsViewModel(platform)
    val mainViewModel = MainViewModel(settingsViewModel)

    application {
        Window(
            onCloseRequest = {
                mainViewModel.releaseResources()
                DesktopBrowser.dispose()
                exitApplication()
            },
            title = "IDEaz",
            // Phone-ish by default, since the layout is built for one; resizable.
            state = rememberWindowState(size = DpSize(440.dp, 900.dp)),
        ) {
            val themeMode by settingsViewModel.themeMode.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (themeMode) {
                SettingsViewModel.THEME_DARK -> true
                SettingsViewModel.THEME_LIGHT -> false
                else -> systemDark
            }
            IDEazTheme(darkTheme = darkTheme) {
                Box(Modifier.fillMaxSize()) {
                    MainScreen(viewModel = mainViewModel)
                    NoticeHost(Modifier.align(Alignment.BottomCenter).padding(16.dp))
                }
            }
        }
    }
}

/** Shows [DesktopNotices] the way Android shows a Toast: briefly, then gone. */
@androidx.compose.runtime.Composable
private fun NoticeHost(modifier: Modifier) {
    var current by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    LaunchedEffect(Unit) {
        DesktopNotices.messages.collect { current = it }
    }
    LaunchedEffect(current) {
        val shown = current ?: return@LaunchedEffect
        delay(if (shown.second) 3500 else 2000)
        if (current == shown) current = null
    }
    current?.let { (message, _) ->
        Snackbar(modifier = modifier) { Text(message) }
    }
}
