package com.hereliesaz.ideaz.platform

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.documentfile.provider.DocumentFile
import androidx.preference.PreferenceManager
import com.hereliesaz.ideaz.BuildConfig
import com.hereliesaz.ideaz.ai.AiModeBrowser
import com.hereliesaz.ideaz.ai.AiPlatform
import com.hereliesaz.ideaz.ai.AndroidAiModeBrowser
import com.hereliesaz.ideaz.ai.ConversationalAiClient
import com.hereliesaz.ideaz.ai.GeminiAdapter
import com.hereliesaz.ideaz.ai.GoogleAiModeClient
import com.hereliesaz.ideaz.ai.IdeTools
import com.hereliesaz.ideaz.ai.RepoAwareClient
import com.hereliesaz.ideaz.ai.aive.AiveTransport
import com.hereliesaz.ideaz.ai.aive.AiveTransports
import com.hereliesaz.ideaz.ai.bridge.FallbackAdapter
import com.hereliesaz.ideaz.ai.bridge.GeminiAppBridgeAdapter
import com.hereliesaz.ideaz.ui.AiModel
import com.hereliesaz.ideaz.ui.AiModels
import com.hereliesaz.ideaz.ui.SettingsViewModel
import com.hereliesaz.ideaz.utils.AndroidKeystoreCredentialStore
import com.hereliesaz.ideaz.utils.CredentialStore
import com.hereliesaz.ideaz.utils.LogcatReader
import com.hereliesaz.ideaz.utils.ProjectFileObserver
import java.io.File
import java.io.InputStream

@Volatile private var processServices: Pair<Application, PlatformServices>? = null

/**
 * The one [PlatformServices] for this process (see [androidPlatformServices]). Keyed to the
 * Application so a test run's fresh Application gets its own.
 */
fun androidPlatformServicesFor(app: Application): PlatformServices {
    processServices?.takeIf { it.first === app }?.let { return it.second }
    return synchronized(PlatformServices::class) {
        processServices?.takeIf { it.first === app }?.second
            ?: androidPlatformServices(app).also { processServices = app to it }
    }
}

/**
 * Builds Android [PlatformServices]: SharedPreferences, the Android Keystore, filesDir,
 * Toast. The app uses the per-process [androidPlatformServicesFor]; tests build their own
 * with a substitute [credentials] store.
 */
fun androidPlatformServices(
    app: Application,
    credentials: CredentialStore = AndroidKeystoreCredentialStore(app),
): PlatformServices = PlatformServices(
    prefs = SharedPreferencesStore(PreferenceManager.getDefaultSharedPreferences(app)),
    credentials = credentials,
    dirs = object : AppDirs {
        override val filesDir: File get() = app.filesDir
        override val projectsDir: File get() = app.filesDir
    },
    notifier = object : Notifier {
        private val main = Handler(Looper.getMainLooper())
        override fun show(message: String, long: Boolean) {
            main.post { Toast.makeText(app, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show() }
        }
    },
    urlOpener = object : UrlOpener {
        override fun open(url: String): Boolean = runCatching {
            app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    },
    clipboard = object : Clipboard {
        override fun setText(text: String, label: String) {
            val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
        }
        override fun getText(): String? {
            val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            return cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(app)?.toString()
        }
    },
    assets = object : AssetSource {
        override fun list(path: String): List<String>? = runCatching { app.assets.list(path)?.toList() }.getOrNull()
        override fun open(path: String): InputStream? = runCatching { app.assets.open(path) }.getOrNull()
    },
    hooks = AndroidHooks(app),
    ai = AndroidAiPlatform(app),
    commandBridge = termuxBridgeOrNull(app),
    flags = PlatformFlags(
        isAndroid = true,
        externalAiAutomation = BuildConfig.EXTERNAL_AI_AUTOMATION,
        appVersion = runCatching {
            "v${app.packageManager.getPackageInfo(app.packageName, 0).versionName}"
        }.getOrDefault("Unknown"),
    ),
)

/** [KeyValueStore] over [SharedPreferences]; the listener map keeps registrations strong. */
class SharedPreferencesStore(private val prefs: SharedPreferences) : KeyValueStore {
    private val listeners = mutableMapOf<(String?) -> Unit, SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun getString(key: String, defValue: String?) = prefs.getString(key, defValue)
    override fun getBoolean(key: String, defValue: Boolean) = prefs.getBoolean(key, defValue)
    override fun getInt(key: String, defValue: Int) = prefs.getInt(key, defValue)
    override fun getLong(key: String, defValue: Long) = prefs.getLong(key, defValue)
    override fun getFloat(key: String, defValue: Float) = prefs.getFloat(key, defValue)
    override fun getStringSet(key: String, defValue: Set<String>?): Set<String>? = prefs.getStringSet(key, defValue)
    override fun contains(key: String) = prefs.contains(key)
    override val all: Map<String, *> get() = prefs.all
    override fun edit(): KeyValueStore.Editor = EditorImpl(prefs.edit())

    override fun addChangeListener(listener: (String?) -> Unit) {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> listener(key) }
        synchronized(listeners) { listeners[listener] = l }
        prefs.registerOnSharedPreferenceChangeListener(l)
    }

    override fun removeChangeListener(listener: (String?) -> Unit) {
        synchronized(listeners) { listeners.remove(listener) }?.let(prefs::unregisterOnSharedPreferenceChangeListener)
    }

    private class EditorImpl(private val e: SharedPreferences.Editor) : KeyValueStore.Editor {
        override fun putString(key: String, value: String?) = apply { e.putString(key, value) }
        override fun putBoolean(key: String, value: Boolean) = apply { e.putBoolean(key, value) }
        override fun putInt(key: String, value: Int) = apply { e.putInt(key, value) }
        override fun putLong(key: String, value: Long) = apply { e.putLong(key, value) }
        override fun putFloat(key: String, value: Float) = apply { e.putFloat(key, value) }
        override fun putStringSet(key: String, value: Set<String>?) = apply { e.putStringSet(key, value) }
        override fun remove(key: String) = apply { e.remove(key) }
        override fun clear() = apply { e.clear() }
        override fun commit(): Boolean = e.commit()
        override fun apply() = e.apply()
    }
}

private class AndroidHooks(private val app: Application) : PlatformHooks {
    override val systemLog = LogcatReader.observe()

    override fun watchProject(dir: File, onChange: () -> Unit): AutoCloseable {
        val observer = ProjectFileObserver(dir.absolutePath, onChange)
        observer.startWatching()
        return AutoCloseable { observer.stopWatching() }
    }

    override fun requestInspect(x: Float, y: Float) {
        val intent = Intent("com.hereliesaz.ideaz.INSPECT_WEB").apply {
            putExtra("X", x)
            putExtra("Y", y)
            setPackage(app.packageName)
        }
        app.sendBroadcast(intent)
    }

    override fun openExternalTree(uri: String): ExternalTree? {
        val u = Uri.parse(uri)
        val doc = if (u.scheme == "file" && u.path != null) {
            DocumentFile.fromFile(File(u.path!!))
        } else {
            try {
                // Persist permissions across reboots
                val takeFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                app.contentResolver.takePersistableUriPermission(u, takeFlags)
            } catch (e: Exception) {
                // Ignore if persistence is not supported (e.g., file://)
            }
            DocumentFile.fromTreeUri(app, u)
        } ?: return null
        return if (doc.isDirectory) DocumentTree(doc) else null
    }

    private inner class DocumentTree(private val doc: DocumentFile) : ExternalTree {
        override val name: String? get() = doc.name
        override val isDirectory: Boolean get() = doc.isDirectory
        override fun children(): List<ExternalTree> = doc.listFiles().map { DocumentTree(it) }
        override fun openInput(): InputStream? = app.contentResolver.openInputStream(doc.uri)
    }

    override fun readUri(uri: String): ByteArray? =
        runCatching { app.contentResolver.openInputStream(Uri.parse(uri))?.use { it.readBytes() } }.getOrNull()

    override fun writeUri(uri: String, bytes: ByteArray): Boolean =
        app.contentResolver.openOutputStream(Uri.parse(uri))?.use { it.write(bytes); true } ?: false

    override suspend fun exportProjects(uri: String): Boolean =
        com.hereliesaz.ideaz.utils.BackupManager.exportData(app, Uri.parse(uri))

    override suspend fun importProjects(uri: String): Boolean =
        com.hereliesaz.ideaz.utils.BackupManager.importData(app, Uri.parse(uri))

    override fun deleteLegacyPreferences(name: String) {
        app.deleteSharedPreferences(name)
    }
}

/** google-genai Gemini, the installed-Gemini bridge, Binder Aive and Google AI Mode. */
class AndroidAiPlatform(private val context: Context) : AiPlatform {
    override fun createSpecial(
        model: AiModel,
        tools: IdeTools,
        settings: SettingsViewModel,
        appName: String,
    ): ConversationalAiClient? {
        if (model.id == AiModels.GEMINI_FLASH && BuildConfig.EXTERNAL_AI_AUTOMATION) {
            val bridge: ConversationalAiClient = GeminiAppBridgeAdapter(context, tools)
            val key = settings.getApiKey(model.providerKey).orEmpty()
            if (key.isBlank()) return bridge

            val wireModel = settings.getWireModelOverride(model.id) ?: model.defaultWireModel
            val apiFallback = RepoAwareClient(GeminiAdapter(key, tools, wireModel), tools, appName)
            return FallbackAdapter(bridge, apiFallback)
        }
        if (model.id == AiModels.GOOGLE_AI_MODE) {
            // One plain question per turn: no repo preamble (it would blow the 1,800-char limit).
            val browser: AiModeBrowser = AndroidAiModeBrowser.get(context)
            return GoogleAiModeClient(browser)
        }
        return null
    }

    override fun geminiApi(apiKey: String, tools: IdeTools, wireModel: String): ConversationalAiClient =
        GeminiAdapter(apiKey, tools, wireModel)

    override fun aive(settings: SettingsViewModel): AiveTransport = AiveTransports.create(context, settings)
}
