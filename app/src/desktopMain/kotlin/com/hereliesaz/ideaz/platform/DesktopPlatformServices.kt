package com.hereliesaz.ideaz.platform

import com.hereliesaz.ideaz.ai.AiPlatform
import com.hereliesaz.ideaz.ai.ConversationalAiClient
import com.hereliesaz.ideaz.ai.GEMINI_OPENAI_COMPAT_URL
import com.hereliesaz.ideaz.ai.IdeTools
import com.hereliesaz.ideaz.ai.OpenAiCompatibleAdapter
import com.hereliesaz.ideaz.ai.aive.AivePairingCode
import com.hereliesaz.ideaz.ai.aive.AiveRelayClient
import com.hereliesaz.ideaz.ai.aive.AiveRunStatus
import com.hereliesaz.ideaz.ai.aive.AiveTransport
import com.hereliesaz.ideaz.ai.aive.AiveTransportSelector
import com.hereliesaz.ideaz.ai.aive.AiveUnavailableException
import com.hereliesaz.ideaz.ui.AiModel
import com.hereliesaz.ideaz.ui.SettingsViewModel
import com.hereliesaz.ideaz.utils.CredentialStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.modes.GCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.io.InputStream
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import javax.swing.JOptionPane
import javax.swing.SwingUtilities

/** Root of everything desktop IDEaz writes: `~/.ideaz` (override with `-Dideaz.home=`). */
fun desktopHome(): File {
    val home = File(System.getProperty("ideaz.home") ?: File(System.getProperty("user.home"), ".ideaz").path)
    if (!home.isDirectory) home.mkdirs()
    restrictToOwner(home.toPath(), directory = true)
    return home
}

/**
 * Messages the desktop shows briefly. The window renders the newest one as a
 * snackbar; Toast has no desktop equivalent.
 */
object DesktopNotices {
    val messages = MutableSharedFlow<Pair<String, Boolean>>(extraBufferCapacity = 16)
}

/** Requests from [PlatformHooks.requestInspect] for the desktop preview to answer. */
object DesktopInspectRequests {
    val requests: SharedFlow<Pair<Float, Float>> get() = _requests
    internal val _requests = MutableSharedFlow<Pair<Float, Float>>(extraBufferCapacity = 4)
}

fun desktopPlatformServices(home: File = desktopHome()): PlatformServices {
    val projects = File(home, "projects").apply { mkdirs() }
    return PlatformServices(
        prefs = JsonFileKeyValueStore(File(home, "prefs.json")),
        credentials = EncryptedFileCredentialStore(File(home, "secrets.enc"), File(home, "secrets.key")),
        dirs = object : AppDirs {
            override val filesDir: File = home
            override val projectsDir: File = projects
        },
        notifier = object : Notifier {
            override fun show(message: String, long: Boolean) {
                println("I/IDEaz: $message")
                DesktopNotices.messages.tryEmit(message to long)
            }
        },
        urlOpener = object : UrlOpener {
            override fun open(url: String): Boolean = runCatching {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(URI(url)); true
                } else {
                    ProcessBuilder("xdg-open", url).start(); true
                }
            }.getOrDefault(false)
        },
        clipboard = object : Clipboard {
            override fun setText(text: String, label: String) {
                runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
            }
            override fun getText(): String? = runCatching {
                Toolkit.getDefaultToolkit().systemClipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String
            }.getOrNull()
        },
        assets = ClasspathAssets,
        hooks = DesktopHooks(projects),
        ai = DesktopAiPlatform,
        flags = PlatformFlags(
            isAndroid = false,
            externalAiAutomation = false,
            appVersion = DesktopHooks::class.java.`package`?.implementationVersion?.let { "v$it" } ?: "desktop",
        ),
    )
}

/**
 * Bundled assets on the classpath under `assets/` (the build copies androidMain/assets
 * there). Classpath folders cannot be listed from a jar, so the build also writes
 * `assets/index.txt`: one relative path per line.
 */
object ClasspathAssets : AssetSource {
    private val index: List<String> by lazy {
        javaClass.getResourceAsStream("/assets/index.txt")?.bufferedReader()?.readLines()?.filter { it.isNotBlank() }.orEmpty()
    }

    override fun list(path: String): List<String>? {
        val prefix = path.trimEnd('/') + "/"
        return index.filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix).substringBefore('/') }
            .distinct()
            .takeIf { it.isNotEmpty() }
    }

    override fun open(path: String): InputStream? = javaClass.getResourceAsStream("/assets/$path")
}

private class DesktopHooks(private val projectsDir: File) : PlatformHooks {
    override val systemLog: Flow<String> = emptyFlow()

    override fun watchProject(dir: File, onChange: () -> Unit): AutoCloseable = ProjectWatcher(dir, onChange)

    override fun requestInspect(x: Float, y: Float) {
        DesktopInspectRequests._requests.tryEmit(x to y)
    }

    override fun openExternalTree(uri: String): ExternalTree? =
        uriToFile(uri).takeIf { it.isDirectory }?.let(::FileExternalTree)

    override fun readUri(uri: String): ByteArray? = runCatching { uriToFile(uri).readBytes() }.getOrNull()

    override fun writeUri(uri: String, bytes: ByteArray): Boolean = runCatching { uriToFile(uri).writeBytes(bytes) }.isSuccess

    /** Zips the projects folder, skipping each project's git objects' lock files and nothing else. */
    override suspend fun exportProjects(uri: String): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            java.util.zip.ZipOutputStream(uriToFile(uri).outputStream()).use { zip ->
                projectsDir.walkTopDown().filter { it.isFile }.forEach { f ->
                    zip.putNextEntry(java.util.zip.ZipEntry(f.relativeTo(projectsDir).invariantSeparatorsPath))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }.onFailure { Platform.logError("Backup", "Export failed", it) }.isSuccess
    }

    override suspend fun importProjects(uri: String): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val root = projectsDir.canonicalFile
            java.util.zip.ZipInputStream(uriToFile(uri).inputStream()).use { zip ->
                generateSequence { zip.nextEntry }.forEach { entry ->
                    val target = File(root, entry.name).canonicalFile
                    require(target.path.startsWith(root.path + File.separator)) { "Entry outside the projects folder: ${entry.name}" }
                    if (entry.isDirectory) target.mkdirs()
                    else { target.parentFile.mkdirs(); target.outputStream().use { zip.copyTo(it) } }
                }
            }
        }.onFailure { Platform.logError("Backup", "Import failed", it) }.isSuccess
    }

    private fun uriToFile(uri: String): File = if (uri.startsWith("file:")) File(URI(uri)) else File(uri)
}

/** Gemini over its OpenAI-compatible endpoint; The Aive only over the relay. */
private object DesktopAiPlatform : AiPlatform {
    override fun createSpecial(model: AiModel, tools: IdeTools, settings: SettingsViewModel, appName: String): ConversationalAiClient? = null

    override fun geminiApi(apiKey: String, tools: IdeTools, wireModel: String): ConversationalAiClient =
        OpenAiCompatibleAdapter(
            baseUrl = GEMINI_OPENAI_COMPAT_URL,
            apiKey = apiKey,
            modelResolver = { wireModel },
            tools = tools,
        )

    override fun aive(settings: SettingsViewModel): AiveTransport = AiveTransportSelector(
        local = NoLocalAive,
        localInstalled = { false },
        relayFactory = { AivePairingCode.parseOrNull(settings.getAivePairingCode())?.let { AiveRelayClient(it) } },
    )

    private object NoLocalAive : AiveTransport {
        override val isRemote: Boolean = false
        private fun none(): Nothing = throw AiveUnavailableException("The Aive has no local route on desktop.")
        override suspend fun prompt(prompt: String, providerId: String?, model: String?): String = none()
        override suspend fun launchWorkflow(projectName: String, objective: String, repositoryUrl: String?): String? = none()
        override fun watchRun(): Flow<AiveRunStatus> = emptyFlow()
        override fun openAive(): Boolean = false
    }
}

/** Polls the project tree's newest modification time once a second; cheap for project-sized trees. */
private class ProjectWatcher(private val root: File, private val onChange: () -> Unit) : AutoCloseable {
    @Volatile private var running = true
    private val skip = setOf(".git", "node_modules", "build", "dist", ".cache", "__ideaz__")

    private fun stamp(): Long {
        var newest = 0L
        root.walkTopDown().onEnter { it.name !in skip }.forEach { newest = maxOf(newest, it.lastModified()) }
        return newest
    }

    private val thread = Thread({
        var last = stamp()
        while (running) {
            try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
            val now = runCatching { stamp() }.getOrDefault(last)
            if (now != last) { last = now; onChange() }
        }
    }, "ideaz-project-watcher").apply { isDaemon = true; start() }

    override fun close() { running = false; thread.interrupt() }
}

/**
 * Preferences in one JSON file. Each value keeps its type (`{"t":"s","v":...}`) so a
 * stored Int reads back as an Int, the way SharedPreferences behaves. Writes go to a
 * temporary file and replace the old one atomically.
 */
class JsonFileKeyValueStore(private val file: File) : KeyValueStore {
    private val lock = Any()
    private val values: MutableMap<String, Any> = load()
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(String?) -> Unit>()

    private fun load(): MutableMap<String, Any> {
        if (!file.isFile) return mutableMapOf()
        return runCatching {
            Json.parseToJsonElement(file.readText()).jsonObject.mapValues { (_, e) ->
                val o = e.jsonObject
                val v = o.getValue("v")
                when (o.getValue("t").jsonPrimitive.content) {
                    "b" -> v.jsonPrimitive.boolean
                    "i" -> v.jsonPrimitive.int
                    "l" -> v.jsonPrimitive.long
                    "f" -> v.jsonPrimitive.float
                    "ss" -> v.jsonArray.map { it.jsonPrimitive.content }.toSet()
                    else -> v.jsonPrimitive.content
                } as Any
            }.toMutableMap()
        }.getOrElse {
            Platform.logError("Prefs", "Unreadable ${file.path}; starting empty", it)
            mutableMapOf()
        }
    }

    private fun save(): Boolean = runCatching {
        val json = buildJsonObject {
            synchronized(lock) { values.toMap() }.forEach { (k, v) ->
                put(k, when (v) {
                    is Boolean -> JsonObject(mapOf("t" to JsonPrimitive("b"), "v" to JsonPrimitive(v)))
                    is Int -> JsonObject(mapOf("t" to JsonPrimitive("i"), "v" to JsonPrimitive(v)))
                    is Long -> JsonObject(mapOf("t" to JsonPrimitive("l"), "v" to JsonPrimitive(v)))
                    is Float -> JsonObject(mapOf("t" to JsonPrimitive("f"), "v" to JsonPrimitive(v)))
                    is Set<*> -> JsonObject(mapOf("t" to JsonPrimitive("ss"), "v" to JsonArray(v.map { JsonPrimitive(it.toString()) })))
                    else -> JsonObject(mapOf("t" to JsonPrimitive("s"), "v" to JsonPrimitive(v.toString())))
                })
            }
        }
        writeAtomically(file, json.toString().toByteArray())
    }.onFailure { Platform.logError("Prefs", "Could not write ${file.path}", it) }.isSuccess

    private inline fun <reified T> get(key: String): T? = synchronized(lock) { values[key] } as? T

    override fun getString(key: String, defValue: String?) = get<String>(key) ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = get<Boolean>(key) ?: defValue
    override fun getInt(key: String, defValue: Int) = get<Int>(key) ?: defValue
    override fun getLong(key: String, defValue: Long) = get<Long>(key) ?: defValue
    override fun getFloat(key: String, defValue: Float) = get<Float>(key) ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValue: Set<String>?) = (get<Set<*>>(key) as Set<String>?) ?: defValue
    override fun contains(key: String) = synchronized(lock) { key in values }
    override val all: Map<String, *> get() = synchronized(lock) { values.toMap() }
    override fun addChangeListener(listener: (String?) -> Unit) { listeners += listener }
    override fun removeChangeListener(listener: (String?) -> Unit) { listeners -= listener }

    override fun edit(): KeyValueStore.Editor = object : KeyValueStore.Editor {
        private val puts = LinkedHashMap<String, Any?>()
        private var clear = false
        override fun putString(key: String, value: String?) = apply { puts[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { puts[key] = value }
        override fun putInt(key: String, value: Int) = apply { puts[key] = value }
        override fun putLong(key: String, value: Long) = apply { puts[key] = value }
        override fun putFloat(key: String, value: Float) = apply { puts[key] = value }
        override fun putStringSet(key: String, value: Set<String>?) = apply { puts[key] = value?.toSet() }
        override fun remove(key: String) = apply { puts[key] = null }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            synchronized(lock) {
                if (clear) values.clear()
                puts.forEach { (k, v) -> if (v == null) values.remove(k) else values[k] = v }
            }
            val ok = save()
            if (clear) listeners.forEach { it(null) }
            puts.keys.forEach { k -> listeners.forEach { it(k) } }
            return ok
        }
        override fun apply() { commit() }
    }
}

/**
 * Secrets encrypted with AES-256-GCM (BouncyCastle) under a random per-install key kept
 * beside them in a file readable only by its owner. Not as strong as a hardware keystore -
 * anything running as this user can read both files - but no secret is ever on disk in
 * the clear, and the key never leaves this machine (settings exports carry no key).
 */
class EncryptedFileCredentialStore(private val dataFile: File, private val keyFile: File) : CredentialStore {
    private val lock = Any()
    private val random = SecureRandom()

    private val key: ByteArray by lazy {
        if (keyFile.isFile) keyFile.readBytes().also { require(it.size == 32) { "Corrupt key file ${keyFile.path}" } }
        else ByteArray(32).also { random.nextBytes(it); writeAtomically(keyFile, it) }
    }

    private fun readAll(): MutableMap<String, String> {
        if (!dataFile.isFile) return mutableMapOf()
        return Json.parseToJsonElement(dataFile.readText()).jsonObject
            .mapValues { it.value.jsonPrimitive.content }.toMutableMap()
    }

    private fun writeAll(map: Map<String, String>) {
        writeAtomically(dataFile, JsonObject(map.mapValues { JsonPrimitive(it.value) }).toString().toByteArray())
    }

    private fun cipher(encrypt: Boolean, iv: ByteArray, aad: String) = GCMBlockCipher.newInstance(AESEngine.newInstance()).apply {
        init(encrypt, AEADParameters(KeyParameter(key), 128, iv, aad.toByteArray()))
    }

    /**
     * Null, logged, when the value cannot be decrypted - a replaced key file, a corrupt
     * or truncated entry - as Android's Keystore store does: the user re-enters the key.
     */
    override fun get(key: String): String? = synchronized(lock) {
        try {
            val blob = readAll()[key] ?: return null
            val bytes = Base64.getDecoder().decode(blob)
            require(bytes.size > 12) { "Entry too short" }
            val iv = bytes.copyOfRange(0, 12)
            val c = cipher(false, iv, key)
            val out = ByteArray(c.getOutputSize(bytes.size - 12))
            val n = c.processBytes(bytes, 12, bytes.size - 12, out, 0)
            val len = n + c.doFinal(out, n)
            String(out, 0, len, Charsets.UTF_8)
        } catch (e: org.bouncycastle.crypto.InvalidCipherTextException) {
            Platform.logError("KeyStore", "Could not decrypt '$key'", e); null
        } catch (e: IllegalArgumentException) {
            Platform.logError("KeyStore", "Unreadable entry '$key'", e); null
        } catch (e: kotlinx.serialization.SerializationException) {
            Platform.logError("KeyStore", "Unreadable store ${dataFile.path}", e); null
        }
    }

    override fun put(key: String, value: String) = synchronized(lock) {
        val iv = ByteArray(12).also(random::nextBytes)
        val plain = value.toByteArray(Charsets.UTF_8)
        val c = cipher(true, iv, key)
        val out = ByteArray(c.getOutputSize(plain.size))
        val n = c.processBytes(plain, 0, plain.size, out, 0)
        c.doFinal(out, n)
        writeAll(readAll().apply { put(key, Base64.getEncoder().encodeToString(iv + out)) })
    }

    override fun remove(key: String) = synchronized(lock) {
        val all = readAll()
        if (all.remove(key) != null) writeAll(all)
    }
}

/**
 * Writes [bytes] to a sibling temp file created owner-only (never readable by others, not
 * even briefly), then moves it over [target] atomically.
 */
internal fun writeAtomically(target: File, bytes: ByteArray) {
    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, ".${target.name}.tmp").toPath()
    Files.deleteIfExists(tmp)
    if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
        Files.createFile(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
    } else {
        Files.createFile(tmp)
        restrictToOwner(tmp, directory = false)
    }
    Files.write(tmp, bytes)
    Files.move(tmp, target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}

/** Mode 700/600 on POSIX; elsewhere an ACL granting only the owner. Failures are logged, not fatal. */
internal fun restrictToOwner(path: Path, directory: Boolean) {
    try {
        val views = FileSystems.getDefault().supportedFileAttributeViews()
        if ("posix" in views) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(if (directory) "rwx------" else "rw-------"))
        } else if ("acl" in views) {
            val view = Files.getFileAttributeView(path, AclFileAttributeView::class.java)
            val owner = Files.getOwner(path)
            val entry = AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(owner)
                .setPermissions(AclEntryPermission.entries.toSet())
                .build()
            view.acl = listOf(entry)
        } else {
            Platform.logWarn("Files", "Cannot restrict ${path}: no POSIX or ACL support")
        }
    } catch (e: Exception) {
        Platform.logWarn("Files", "Could not restrict $path to its owner", e)
    }
}

/** Modal error for start-up failures that happen before the Compose window exists. */
internal fun showFatal(message: String) {
    SwingUtilities.invokeLater { JOptionPane.showMessageDialog(null, message, "IDEaz", JOptionPane.ERROR_MESSAGE) }
}
