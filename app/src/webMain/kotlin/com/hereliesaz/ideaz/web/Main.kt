package com.hereliesaz.ideaz.web

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport

/** Browser entry point. Build with `./gradlew :app:wasmJsBrowserDistribution`; see docs/web.md. */
@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    ComposeViewport {
        var state by remember { mutableStateOf<WebIdeState?>(null) }
        LaunchedEffect(Unit) {
            state = WebIdeState(BrowserProjectFileSystem.open(), LocalStorageKeyValueStore, WebCryptoCredentialStore)
            hideLoadingSplash()
        }
        state?.let { WebApp(it) }
    }
}
