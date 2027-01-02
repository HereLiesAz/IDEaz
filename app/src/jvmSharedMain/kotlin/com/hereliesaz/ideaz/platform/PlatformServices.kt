package com.hereliesaz.ideaz.platform

import com.hereliesaz.ideaz.ai.AiPlatform
import com.hereliesaz.ideaz.utils.CredentialStore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.io.File
import java.io.InputStream

/**
 * Everything the ViewModels and the shared UI need from the host OS, injected
 * once at start-up: `MainApplication` builds the Android set, the desktop
 * `Main.kt` builds the desktop set. Nothing in jvmSharedMain reaches for an
 * Android or AWT API directly; it goes through one of these.
 */
class PlatformServices(
    val prefs: KeyValueStore,
    val credentials: CredentialStore,
    val dirs: AppDirs,
    val notifier: Notifier,
    val urlOpener: UrlOpener,
    val clipboard: Clipboard,
    val assets: AssetSource,
    val hooks: PlatformHooks,
    val ai: AiPlatform,
    val flags: PlatformFlags,
    /** Runs commands in Termux; null where there is no Termux to reach (desktop, the Play build). */
    val commandBridge: com.hereliesaz.ideaz.blood.CommandBridge? = null,
)

data class PlatformFlags(
    /** True on Android. Gates the toggles for features only Android has (overlay, accessibility, logcat). */
    val isAndroid: Boolean,
    /** The installed-Gemini bridge is compiled in (GitHub Android builds only). */
    val externalAiAutomation: Boolean,
    /** Shown in Settings → About. */
    val appVersion: String,
)

/** A SharedPreferences-shaped store. Android wraps SharedPreferences; desktop keeps `~/.ideaz/prefs.json`. */
interface KeyValueStore {
    fun getString(key: String, defValue: String?): String?
    fun getBoolean(key: String, defValue: Boolean): Boolean
    fun getInt(key: String, defValue: Int): Int
    fun getLong(key: String, defValue: Long): Long
    fun getFloat(key: String, defValue: Float): Float
    fun getStringSet(key: String, defValue: Set<String>?): Set<String>?
    fun contains(key: String): Boolean
    val all: Map<String, *>
    fun edit(): Editor
    fun addChangeListener(listener: (String?) -> Unit)
    fun removeChangeListener(listener: (String?) -> Unit)

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun putInt(key: String, value: Int): Editor
        fun putLong(key: String, value: Long): Editor
        fun putFloat(key: String, value: Float): Editor
        fun putStringSet(key: String, value: Set<String>?): Editor
        fun remove(key: String): Editor
        fun clear(): Editor
        fun commit(): Boolean
        fun apply()
    }
}

/** Same shape as androidx.core's `SharedPreferences.edit {}`. */
inline fun KeyValueStore.edit(commit: Boolean = false, action: KeyValueStore.Editor.() -> Unit) {
    val editor = edit()
    action(editor)
    if (commit) editor.commit() else editor.apply()
}

/** Emits the key of every change (null for a clear). */
fun KeyValueStore.changes(): Flow<String?> = callbackFlow {
    val listener: (String?) -> Unit = { trySend(it) }
    addChangeListener(listener)
    awaitClose { removeChangeListener(listener) }
}

interface AppDirs {
    /** Private app storage (Android `filesDir`, desktop `~/.ideaz`). */
    val filesDir: File
    /** Where new projects are created (Android `filesDir`, desktop `~/.ideaz/projects`). */
    val projectsDir: File
}

/** Replaces Toast: a short message the user sees and does not have to dismiss. */
interface Notifier {
    fun show(message: String, long: Boolean = false)
}

interface UrlOpener {
    /** Opens [url] in the system browser. False when nothing could open it. */
    fun open(url: String): Boolean
}

interface Clipboard {
    fun setText(text: String, label: String = "IDEaz")
    fun getText(): String?
}

/** Read-only bundled files: Android assets, desktop classpath resources under `assets/`. */
interface AssetSource {
    /** Child names of [path], or null/empty when it is a file or missing. */
    fun list(path: String): List<String>?
    fun open(path: String): InputStream?
    fun readText(path: String): String? = open(path)?.use { it.bufferedReader().readText() }
}

/** One node of a folder the user picked outside app storage (SAF tree on Android, a plain folder on desktop). */
interface ExternalTree {
    val name: String?
    val isDirectory: Boolean
    fun children(): List<ExternalTree>
    fun openInput(): InputStream?
}

/** Host behaviours with no common shape: each target does what it can and no-ops the rest. */
interface PlatformHooks {
    /** System log lines for the IDE log tab (Android logcat; nothing on desktop). */
    val systemLog: Flow<String>

    /** Calls [onChange] when a file under [dir] changes. Close to stop. */
    fun watchProject(dir: File, onChange: () -> Unit): AutoCloseable

    /** Asks the preview to identify the element at ([x], [y]) device pixels. */
    fun requestInspect(x: Float, y: Float)

    /** Opens a picked folder [uri] for import, or null when it is not a readable folder. */
    fun openExternalTree(uri: String): ExternalTree?

    /** Reads the whole document at [uri] (content:// on Android, a path or file: URI on desktop). */
    fun readUri(uri: String): ByteArray?

    /** Replaces the document at [uri] with [bytes]. */
    fun writeUri(uri: String, bytes: ByteArray): Boolean

    /** Zips every project into the document at [uri]. */
    suspend fun exportProjects(uri: String): Boolean

    /** Unzips a [exportProjects] archive over the local projects. */
    suspend fun importProjects(uri: String): Boolean

    /** Deletes a named legacy preferences file, where such a thing exists. */
    fun deleteLegacyPreferences(name: String) {}
}

/** A leaf [ExternalTree] / [PlatformHooks.openExternalTree] over plain [File]s. */
class FileExternalTree(private val file: File) : ExternalTree {
    override val name: String? get() = file.name
    override val isDirectory: Boolean get() = file.isDirectory
    override fun children(): List<ExternalTree> = file.listFiles()?.map(::FileExternalTree).orEmpty()
    override fun openInput(): InputStream? = runCatching { file.inputStream() }.getOrNull()
}

/** `android.util.Log`-shaped logging over [Platform], so moved code keeps its call sites. */
object Log {
    fun d(tag: String, msg: String) = Platform.logDebug(tag, msg)
    fun i(tag: String, msg: String) = Platform.logDebug(tag, msg)
    fun w(tag: String, msg: String, tr: Throwable? = null) = Platform.logWarn(tag, msg, tr)
    fun w(tag: String, tr: Throwable) = Platform.logWarn(tag, tr.message ?: "", tr)
    fun e(tag: String, msg: String, tr: Throwable? = null) = Platform.logError(tag, msg, tr)
}
