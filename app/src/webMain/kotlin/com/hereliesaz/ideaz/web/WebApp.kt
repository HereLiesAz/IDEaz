package com.hereliesaz.ideaz.web

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.hereliesaz.aznavrail.AzButton
import com.hereliesaz.aznavrail.AzHostActivityLayout
import com.hereliesaz.aznavrail.AzTextBox
import com.hereliesaz.aznavrail.model.AzButtonShape
import com.hereliesaz.aznavrail.model.AzDockingSide
import com.hereliesaz.aznavrail.model.AzHeaderIconShape
import kotlinx.coroutines.launch

// Monochrome, per docs/UI_UX.md; the one accent is the rail's active item,
// matching the Android app's RailActiveOnDark.
private val Black = Color(0xFF000000)
private val DarkGrey = Color(0xFF1C1C1E)
private val MediumGrey = Color(0xFF3A3A3C)
private val LightGrey = Color(0xFF8E8E93)
private val White = Color(0xFFFFFFFF)
private val RailActive = Color(0xFFFFC107)

private val WebColors = darkColorScheme(
    primary = White, onPrimary = Black,
    secondary = LightGrey, onSecondary = Black,
    background = Black, onBackground = White,
    surface = Black, onSurface = White,
    surfaceVariant = DarkGrey, onSurfaceVariant = LightGrey,
    outline = MediumGrey,
)

private const val PROJECT = "project"
private const val FILES = "files"
private const val CHAT = "chat"
private const val SETTINGS = "settings"

@Composable
fun WebApp(state: WebIdeState) {
    MaterialTheme(colorScheme = WebColors) {
        Surface(Modifier.fillMaxSize(), color = Black) {
            val nav = rememberNavController()
            val entry by nav.currentBackStackEntryAsState()
            var route by remember { mutableStateOf(if (state.project == null) PROJECT else FILES) }
            LaunchedEffect(Unit) { state.refreshProjects() }

            fun go(r: String) { route = r }
            fun shape(r: String) = if (r == route) AzButtonShape.RECTANGLE else AzButtonShape.NONE

            AzHostActivityLayout(
                navController = nav,
                modifier = Modifier.fillMaxSize(),
                currentDestination = entry?.destination?.route ?: route,
                isLandscape = null,
            ) {
                azConfig(packButtons = true, dockingSide = AzDockingSide.LEFT, railItemWidth = 72.dp)
                azTheme(
                    defaultShape = AzButtonShape.NONE,
                    headerIconShape = AzHeaderIconShape.NONE,
                    activeColor = RailActive,
                )
                azRailItem(id = PROJECT, text = "Project", color = White, shape = shape(PROJECT), onClick = { go(PROJECT) })
                azRailItem(id = CHAT, text = "Chat", color = White, shape = shape(CHAT), onClick = { go(CHAT) })
                azRailItem(id = FILES, text = "Files", color = White, shape = shape(FILES), onClick = { go(FILES) })
                azRailItem(id = SETTINGS, text = "Settings", color = White, shape = shape(SETTINGS), onClick = { go(SETTINGS) })

                onscreen {
                    Box(Modifier.fillMaxSize().background(Black)) {
                        when (route) {
                            PROJECT -> ProjectScreen(state, onOpened = { go(FILES) })
                            CHAT -> ChatScreen(state)
                            FILES -> FilesScreen(state)
                            else -> SettingsScreen(state)
                        }
                    }
                }
            }
            if (route != FILES) BrowserPreview.hide()
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() }.padding(bottom = 8.dp))
}

@Composable
private fun StatusLine(state: WebIdeState) {
    if (state.status.isNotEmpty()) Text(state.status, color = LightGrey, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
}

@Composable
private fun ProjectScreen(state: WebIdeState, onOpened: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Heading("Create a project")
        Text("A no-build web starter (index.html, style.css, main.js) is written to browser storage (${state.fs.backend}).", color = LightGrey)
        Spacer(Modifier.height(8.dp))
        AzTextBox(value = name, onValueChange = { name = it }, hint = "Project name", onSubmit = { }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        AzButton(onClick = { scope.launch { if (state.createProject(name)) { name = ""; onOpened() } } }, text = "Create")
        StatusLine(state)
        Spacer(Modifier.height(24.dp))
        Heading("Projects")
        if (state.projects.isEmpty()) Text("None yet.", color = LightGrey)
        state.projects.forEach { p ->
            Text(
                (if (p == state.project) "▸ " else "  ") + p,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable { scope.launch { state.selectProject(p); onOpened() } }
                    .padding(vertical = 14.dp),
            )
        }
    }
}

@Composable
private fun FilesScreen(state: WebIdeState) {
    val scope = rememberCoroutineScope()
    val project = state.project
    if (project == null) {
        Column(Modifier.padding(16.dp)) { Heading("Files"); Text("Open or create a project first.", color = LightGrey) }
        return
    }
    var newName by remember { mutableStateOf("") }
    Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.width(200.dp)) {
            Heading(project)
            LazyColumn(Modifier.weight(1f)) {
                items(state.files, key = { it.path }) { f ->
                    val depth = state.relative(f.path).count { it == '/' }
                    Text(
                        (if (f.isDirectory) "▾ " else "") + f.name,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        color = if (f.path == state.openFile) RailActive else White,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)
                            .clickable(enabled = !f.isDirectory) { scope.launch { state.open(f.path) } }
                            .padding(start = (depth * 12).dp, top = 10.dp),
                    )
                }
            }
            AzTextBox(value = newName, onValueChange = { newName = it }, hint = "new-file.js", onSubmit = { }, modifier = Modifier.fillMaxWidth())
            AzButton(onClick = { scope.launch { state.newFile(newName); newName = "" } }, text = "New file")
        }
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    state.openFile?.let { state.relative(it) + if (state.dirty) " •" else "" } ?: "No file open",
                    fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f).padding(top = 12.dp),
                )
                AzButton(onClick = { scope.launch { state.save() } }, text = "Save")
                AzButton(onClick = { scope.launch { state.deleteOpenFile() } }, text = "Delete")
            }
            StatusLine(state)
            BasicTextField(
                value = state.editorText,
                onValueChange = { state.editorText = it; state.dirty = true },
                textStyle = TextStyle(color = White, fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                cursorBrush = SolidColor(White),
                modifier = Modifier.fillMaxWidth().weight(1f).border(1.dp, MediumGrey).padding(8.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
        Column(Modifier.weight(1f)) {
            Text("Preview", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() }.padding(bottom = 8.dp))
            PreviewPane(project, state.previewVersion, Modifier.fillMaxWidth().weight(1f))
        }
    }
}

/** Reserves space in the layout and lays the real <iframe> over it. */
@Composable
private fun PreviewPane(project: String, version: Int, modifier: Modifier) {
    var bounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    Box(modifier.border(1.dp, MediumGrey).onGloballyPositioned { bounds = it.boundsInWindow() })
    LaunchedEffect(project, version, bounds) {
        bounds?.let { BrowserPreview.show(project, it.left, it.top, it.width, it.height, version) }
    }
    DisposableEffect(Unit) { onDispose { BrowserPreview.hide() } }
}

@Composable
private fun ChatScreen(state: WebIdeState) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(state.messages.size) { if (state.messages.isNotEmpty()) list.animateScrollToItem(state.messages.size - 1) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Heading("Chat")
        Text(
            "${state.model.label} · " + (if (state.project != null) "project ${state.project} as context" else "no project open"),
            color = LightGrey, fontSize = 13.sp,
        )
        if (!state.reachable(state.model)) {
            Text("This model's host blocks browser requests; set a relay URL in Settings.", color = RailActive, fontSize = 13.sp)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), state = list) {
            items(state.messages) { m ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(m.role, color = if (m.role == "error") RailActive else LightGrey, fontSize = 12.sp)
                    Text(m.content, fontFamily = if (m.role == "assistant") FontFamily.Monospace else FontFamily.Default, fontSize = 14.sp)
                }
            }
            if (state.chatBusy) item { Text("Waiting for ${state.model.label}…", color = LightGrey) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AzTextBox(value = input, onValueChange = { input = it }, hint = "Ask about this project", onSubmit = { }, modifier = Modifier.weight(1f))
            AzButton(onClick = { val t = input; input = ""; scope.launch { state.send(t) } }, text = "Send")
        }
    }
}

@Composable
private fun SettingsScreen(state: WebIdeState) {
    val scope = rememberCoroutineScope()
    var relay by remember { mutableStateOf(state.relayUrl) }
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Heading("Relay")
        Text(
            "Optional. Your own Cloudflare Worker (relay/ in the IDEaz repo) for AI hosts without CORS and for git. " +
                "Empty: only hosts that allow browser requests are used.",
            color = LightGrey,
        )
        AzTextBox(value = relay, onValueChange = { relay = it }, hint = "https://ideaz-relay.<you>.workers.dev", onSubmit = { }, modifier = Modifier.fillMaxWidth())
        AzButton(onClick = { state.setRelay(relay); state.status = "Relay ${if (relay.isBlank()) "cleared" else "saved"}." }, text = "Save relay")
        var token by remember { mutableStateOf("") }
        var tokenSaved by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { tokenSaved = !state.apiKey(WebIdeState.RELAY_TOKEN).isNullOrEmpty() }
        Text(
            "Relay access token" + (if (tokenSaved) " (saved)" else "") +
                ": the RELAY_TOKEN set on your Worker, sent as X-IDEaz-Relay. Stored encrypted like API keys.",
            color = LightGrey, modifier = Modifier.padding(top = 12.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AzTextBox(value = token, onValueChange = { token = it }, hint = "relay token", secret = true, onSubmit = { }, modifier = Modifier.weight(1f))
            AzButton(onClick = { scope.launch { state.setApiKey(WebIdeState.RELAY_TOKEN, token); tokenSaved = token.isNotBlank(); token = "" } }, text = "Save")
        }
        StatusLine(state)
        Spacer(Modifier.height(24.dp))
        Heading("Model")
        WebChatModels.ALL.forEach { m ->
            val how = when {
                state.router.route(m.baseUrl + "/chat/completions") == null -> "needs relay"
                RelayRouter.split(m.baseUrl)?.first in RelayRouter.DEFAULT_CORS_CAPABLE -> "direct"
                else -> "via relay"
            }
            Text(
                (if (m.id == state.modelId) "● " else "○ ") + m.label + "  — " + how,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { state.setModel(m.id) }.padding(vertical = 14.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
        Heading("API keys")
        Text(
            "Stored in IndexedDB, encrypted with AES-GCM under a non-extractable WebCrypto key. This is not a hardware-backed " +
                "store: script running on this origin can still use the key.",
            color = LightGrey,
        )
        WebChatModels.ALL.mapNotNull { it.keyName }.distinct().forEach { keyName ->
            var value by remember(keyName) { mutableStateOf("") }
            var saved by remember(keyName) { mutableStateOf(false) }
            LaunchedEffect(keyName) { saved = !state.apiKey(keyName).isNullOrEmpty() }
            Text(keyName + if (saved) " (saved)" else "", fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AzTextBox(value = value, onValueChange = { value = it }, hint = "key", secret = true, onSubmit = { }, modifier = Modifier.weight(1f))
                AzButton(onClick = { scope.launch { state.setApiKey(keyName, value); saved = value.isNotBlank(); value = "" } }, text = "Save")
            }
        }
    }
}
