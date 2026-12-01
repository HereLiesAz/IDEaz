package com.hereliesaz.ideaz.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.hereliesaz.ideaz.platform.ClasspathAssets
import com.hereliesaz.ideaz.platform.DesktopInspectRequests
import com.hereliesaz.ideaz.platform.Platform
import com.hereliesaz.ideaz.ui.web.DesktopBrowser
import com.hereliesaz.ideaz.ui.web.DesktopPreviewServer
import org.cef.CefApp
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefDisplayHandlerAdapter
import org.cef.handler.CefLoadHandlerAdapter
import org.cef.CefSettings
import java.io.File
import javax.swing.SwingUtilities

/**
 * The desktop preview: the project in an embedded Chromium, served by a loopback
 * [DesktopPreviewServer] under the same rules the Android WebView's asset loader uses.
 *
 * Element selection works like Android's: `ideaz-bridge.js` is injected after each
 * load and supplies `window.ideaz.getElementContext`; a small shim defines
 * `IdeazBridge.onElementTapped` as a POST back to the server. In select mode a click
 * in the page is captured (the Compose tap overlay cannot draw over a native browser
 * window), and [DesktopInspectRequests] answers the same elementFromPoint request the
 * Android INSPECT_WEB broadcast does.
 */
@Composable
actual fun PreviewHost(
    url: String,
    projectDir: File?,
    reloadTrigger: Long,
    hardReloadTrigger: Long,
    selectMode: Boolean,
    onElementContext: (String) -> Unit,
    modifier: Modifier,
) {
    LaunchedEffect(Unit) { DesktopBrowser.start() }
    val state by DesktopBrowser.state.collectAsState()
    when (val s = state) {
        is DesktopBrowser.State.Preparing -> BrowserProgress(s, modifier)
        is DesktopBrowser.State.Failed -> Column(modifier.padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("The preview browser could not start.", style = MaterialTheme.typography.titleMedium)
            Text(s.message, style = MaterialTheme.typography.bodySmall)
        }
        is DesktopBrowser.State.Ready -> ChromiumPreview(
            s.app, url, projectDir, reloadTrigger, hardReloadTrigger, selectMode, onElementContext, modifier,
        )
    }
}

@Composable
private fun BrowserProgress(s: DesktopBrowser.State.Preparing, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (s.percent >= 0f) {
            LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
        } else {
            CircularProgressIndicator()
        }
        Text(
            if (s.percent >= 0f) "${s.stage}: ${s.percent.toInt()}%" else s.stage,
            modifier = Modifier.padding(top = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun ChromiumPreview(
    app: CefApp,
    url: String,
    projectDir: File?,
    reloadTrigger: Long,
    hardReloadTrigger: Long,
    selectMode: Boolean,
    onElementContext: (String) -> Unit,
    modifier: Modifier,
) {
    val currentOnElementContext by rememberUpdatedState(onElementContext)
    val currentSelectMode by rememberUpdatedState(selectMode)
    val server = remember { DesktopPreviewServer { json -> SwingUtilities.invokeLater { currentOnElementContext(json) } } }
    val bridgeJs = remember { ClasspathAssets.readText("ideaz-bridge.js") }
    val client = remember { app.createClient() }
    val browser: CefBrowser = remember {
        client.addLoadHandler(object : CefLoadHandlerAdapter() {
            override fun onLoadError(
                browser: CefBrowser?, frame: CefFrame?, errorCode: org.cef.handler.CefLoadHandler.ErrorCode?, errorText: String?, failedUrl: String?,
            ) {
                Platform.logWarn("Preview", "Load failed: $errorCode $errorText ($failedUrl)")
            }

            override fun onLoadEnd(browser: CefBrowser, frame: CefFrame, httpStatusCode: Int) {
                Platform.logDebug("Preview", "Loaded ${frame.url} ($httpStatusCode)")
                // Bridge only for the project origin: a remote URL gets nothing, as on Android.
                if (!frame.isMain || !frame.url.startsWith(server.origin)) return
                bridgeJs?.let { browser.executeJavaScript(it, frame.url, 0) }
                browser.executeJavaScript(DESKTOP_BRIDGE_SHIM, frame.url, 0)
                browser.executeJavaScript("window.__ideazSetSelect && window.__ideazSetSelect($currentSelectMode);", frame.url, 0)
            }
        })
        client.addDisplayHandler(object : CefDisplayHandlerAdapter() {
            override fun onConsoleMessage(
                browser: CefBrowser?, level: CefSettings.LogSeverity?, message: String?, source: String?, line: Int,
            ): Boolean {
                Platform.logDebug("Preview", "[$level] $message ($source:$line)")
                return false
            }
        })
        // Created with its first page: a windowed CEF browser drops a loadURL issued
        // before its native window exists.
        server.projectDir = projectDir
        client.createBrowser(if (projectDir != null) server.entryUrl else url, false, false)
    }

    DisposableEffect(Unit) {
        onDispose {
            browser.close(true)
            client.dispose()
            server.close()
        }
    }

    // Load (and reload on project / URL change), clearing what the previous project
    // left in the shared origin first - the same teardown WebProjectHost does.
    val firstLoad = remember { booleanArrayOf(true) }
    LaunchedEffect(projectDir, url) {
        if (firstLoad[0]) { firstLoad[0] = false; return@LaunchedEffect }
        server.projectDir = projectDir
        if (browser.url?.startsWith(server.origin) == true) {
            browser.executeJavaScript(CLEAR_ORIGIN_JS, browser.url, 0)
        }
        browser.loadURL(if (projectDir != null) server.entryUrl else url)
    }
    LaunchedEffect(reloadTrigger) { if (reloadTrigger > 0L) browser.reload() }
    LaunchedEffect(hardReloadTrigger) { if (hardReloadTrigger > 0L) browser.reloadIgnoreCache() }
    LaunchedEffect(selectMode) {
        browser.url?.let { browser.executeJavaScript("window.__ideazSetSelect && window.__ideazSetSelect($selectMode);", it, 0) }
    }

    val density = LocalDensity.current.density
    LaunchedEffect(browser) {
        DesktopInspectRequests.requests.collect { (x, y) ->
            val js = """
                (function() {
                    var el = document.elementFromPoint(${x / density}, ${y / density});
                    while (el && el.nodeType !== 1) { el = el.parentElement; }
                    var ctx = el && window.ideaz && window.ideaz.getElementContext(el);
                    if (ctx) { IdeazBridge.onElementTapped(JSON.stringify(ctx)); }
                })();
            """.trimIndent()
            browser.url?.let { browser.executeJavaScript(js, it, 0) }
        }
    }

    SwingPanel(modifier = modifier.fillMaxSize(), factory = { browser.uiComponent })
}

/** `IdeazBridge` for Chromium: posts to the preview server instead of a Java interface. */
private val DESKTOP_BRIDGE_SHIM = """
    (function() {
        if (window.__ideazDesktopShim) { return; }
        window.__ideazDesktopShim = true;
        window.IdeazBridge = {
            onElementTapped: function (json) {
                fetch('${DesktopPreviewServer.BRIDGE_PATH}', { method: 'POST', body: json, credentials: 'same-origin' });
            }
        };
        var selecting = false;
        window.__ideazSetSelect = function (on) {
            selecting = !!on;
            if (window.ideaz) { window.ideaz.selectMode(selecting); }
        };
        document.addEventListener('click', function (e) {
            if (!selecting) { return; }
            e.preventDefault();
            e.stopPropagation();
            var el = e.target;
            while (el && el.nodeType !== 1) { el = el.parentElement; }
            var ctx = el && window.ideaz && window.ideaz.getElementContext(el);
            if (ctx) { window.IdeazBridge.onElementTapped(JSON.stringify(ctx)); }
        }, true);
    })();
""".trimIndent()

private const val CLEAR_ORIGIN_JS =
    "if (navigator.serviceWorker) { navigator.serviceWorker.getRegistrations()" +
        ".then(rs => rs.forEach(r => r.unregister())); }" +
        "try { localStorage.clear(); } catch (e) {}" +
        "try { sessionStorage.clear(); } catch (e) {}" +
        "if (window.indexedDB && indexedDB.databases) {" +
        " indexedDB.databases().then(dbs => dbs.forEach(db => db.name && indexedDB.deleteDatabase(db.name)));" +
        " }" +
        "if (window.caches) { caches.keys().then(keys => keys.forEach(k => caches.delete(k))); }"
