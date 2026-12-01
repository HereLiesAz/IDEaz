package com.hereliesaz.ideaz.web

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.ideaz.platform.storage.CredentialStore
import com.hereliesaz.ideaz.platform.storage.FileEntry
import com.hereliesaz.ideaz.platform.storage.KeyValueStore
import com.hereliesaz.ideaz.platform.storage.ProjectFileSystem
import com.hereliesaz.ideaz.platform.storage.StoragePaths

/** State and actions for the browser IDE. Single-threaded (the browser's), so no locking. */
class WebIdeState(
    val fs: ProjectFileSystem,
    private val kv: KeyValueStore,
    private val credentials: CredentialStore,
    private val chat: WebChatClient = WebChatClient(),
) {
    var projects by mutableStateOf<List<String>>(emptyList()); private set
    var project by mutableStateOf<String?>(kv.get(KEY_PROJECT)); private set
    var files by mutableStateOf<List<FileEntry>>(emptyList()); private set
    var openFile by mutableStateOf<String?>(null); private set
    var editorText by mutableStateOf("")
    var dirty by mutableStateOf(false)
    var status by mutableStateOf("")
    var previewVersion by mutableStateOf(0); private set

    var relayUrl by mutableStateOf(kv.get(KEY_RELAY) ?: ""); private set
    var modelId by mutableStateOf(WebChatModels.byId(kv.get(KEY_MODEL)).id); private set
    val messages = mutableStateListOf<ChatMessage>()
    var chatBusy by mutableStateOf(false); private set

    val router: RelayRouter get() = RelayRouter(relayUrl)
    val model: WebChatModel get() = WebChatModels.byId(modelId)
    fun reachable(m: WebChatModel) = chat.reachable(m, router)

    suspend fun refreshProjects() {
        projects = fs.list("").filter { it.isDirectory }.map { it.name }
        if (project != null && project !in projects) project = null
        refreshFiles()
    }

    suspend fun createProject(rawName: String): Boolean {
        val name = rawName.trim()
        if (!NAME.matches(name)) { status = "Project names use letters, digits, '-' and '_' (1-40)."; return false }
        if (name in projects) { status = "A project named $name already exists."; return false }
        for ((path, text) in WebStarterTemplate.files(name)) fs.write("$name/$path", text)
        status = "Created $name with ${WebStarterTemplate.files(name).size} starter files in ${fs.backend}."
        refreshProjects()
        selectProject(name)
        return true
    }

    suspend fun selectProject(name: String) {
        saveIfDirty()
        project = name
        kv.put(KEY_PROJECT, name)
        openFile = null; editorText = ""; dirty = false
        messages.clear()
        refreshFiles()
        files.firstOrNull { it.name == "index.html" }?.let { open(it.path) }
    }

    suspend fun refreshFiles() {
        val p = project ?: run { files = emptyList(); return }
        files = walk(p)
    }

    private suspend fun walk(dir: String): List<FileEntry> =
        fs.list(dir).flatMap { e -> if (e.isDirectory) listOf(e) + walk(e.path) else listOf(e) }

    suspend fun open(path: String) {
        if (path == openFile) return
        saveIfDirty()
        openFile = path
        editorText = fs.read(path) ?: ""
        dirty = false
    }

    suspend fun save() {
        val path = openFile ?: return
        fs.write(path, editorText)
        dirty = false
        previewVersion++
        status = "Saved ${relative(path)}."
    }

    /** Switching files or projects keeps unsaved edits by saving them first, rather than dropping them. */
    private suspend fun saveIfDirty() {
        if (dirty && openFile != null) save()
    }

    suspend fun newFile(rawName: String) {
        val p = project ?: return
        val rel = runCatching { StoragePaths.normalize(rawName) }.getOrNull()
        if (rel.isNullOrEmpty()) { status = "Invalid file name."; return }
        // write() replaces, so creating over an existing file would empty it.
        if (fs.read("$p/$rel") != null || files.any { it.path == "$p/$rel" }) {
            status = "$rel already exists."
            return
        }
        fs.write("$p/$rel", "")
        refreshFiles()
        open("$p/$rel")
    }

    suspend fun deleteOpenFile() {
        val path = openFile ?: return
        fs.delete(path)
        openFile = null; editorText = ""; dirty = false
        previewVersion++
        refreshFiles()
    }

    fun relative(path: String): String = project?.let { path.removePrefix("$it/") } ?: path

    fun setRelay(url: String) { relayUrl = url.trim(); kv.put(KEY_RELAY, relayUrl.ifEmpty { null }) }
    fun setModel(id: String) { modelId = id; kv.put(KEY_MODEL, id) }
    suspend fun apiKey(name: String): String? = credentials.get(name)
    suspend fun setApiKey(name: String, value: String) { credentials.put(name, value.ifBlank { null }) }

    suspend fun send(text: String) {
        val p = project
        if (text.isBlank() || chatBusy) return
        chatBusy = true
        messages += ChatMessage("user", text)
        try {
            val context = if (p == null) {
                "You are IDEaz, a coding assistant. No project is open."
            } else {
                val contents = files.filter { !it.isDirectory }.map { relative(it.path) to (fs.read(it.path) ?: "") }
                WebChatProtocol.projectContext(p, contents)
            }
            val m = model
            val key = m.keyName?.let { credentials.get(it) }
            val result = chat.complete(
                m, listOf(ChatMessage("system", context)) + messages.filter { it.role != "error" }, key, router,
                relayToken = credentials.get(RELAY_TOKEN),
            )
            messages += result.fold(
                onSuccess = { ChatMessage("assistant", it) },
                onFailure = { ChatMessage("error", it.message ?: it.toString()) },
            )
        } finally {
            chatBusy = false
        }
    }

    companion object {
        /** Encrypted-store name of the relay access token (RELAY_TOKEN on the Worker). */
        const val RELAY_TOKEN = "relay_token"
        private const val KEY_PROJECT = "project"
        private const val KEY_RELAY = "relayUrl"
        private const val KEY_MODEL = "model"
        private val NAME = Regex("[A-Za-z0-9_-]{1,40}")
    }
}
