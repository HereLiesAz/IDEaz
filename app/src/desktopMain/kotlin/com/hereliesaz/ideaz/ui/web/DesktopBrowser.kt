package com.hereliesaz.ideaz.ui.web

import com.hereliesaz.ideaz.platform.Platform
import com.hereliesaz.ideaz.platform.desktopHome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import me.friwi.jcefmaven.CefAppBuilder
import me.friwi.jcefmaven.EnumProgress
import me.friwi.jcefmaven.MavenCefAppHandlerAdapter
import org.cef.CefApp
import java.io.File

/**
 * The one embedded Chromium (JCEF) the desktop preview uses.
 *
 * On a JetBrains Runtime with JCEF (the toolchain `:app:run` uses) Chromium is already
 * part of the JDK and only needs starting. On any other JDK it is not shipped with IDEaz: on first launch jcefmaven downloads the natives
 * for this OS from Maven Central (~150 MB) into `~/.ideaz/jcef` and unpacks them. That
 * takes a while, so [state] reports each stage and the preview shows it instead of a
 * blank pane. Later launches find the install and only initialise.
 */
object DesktopBrowser {

    sealed interface State {
        /** [percent] is 0..100, or negative when the stage has no measurable progress. */
        data class Preparing(val stage: String, val percent: Float) : State
        data class Ready(val app: CefApp) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Preparing("Starting the preview browser", -1f))
    val state: StateFlow<State> = _state

    @Volatile private var started = false

    /** Starts installing/initialising Chromium in the background. Idempotent. */
    fun start() {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
        }
        Thread({
            try {
                if (ModuleLayer.boot().findModule("jcef").isPresent) {
                    _state.value = State.Ready(startBundledJcef())
                    return@Thread
                }
                val builder = CefAppBuilder()
                builder.setInstallDir(File(desktopHome(), "jcef"))
                // jcefmaven's own mirrors plus Google's copy of Maven Central, which helps
                // when Central rate-limits a shared address.
                builder.mirrors = builder.mirrors + NATIVES_MIRROR
                builder.setProgressHandler { stage, percent ->
                    _state.value = State.Preparing(label(stage), percent)
                }
                builder.cefSettings.windowless_rendering_enabled = false
                builder.cefSettings.cache_path = File(desktopHome(), "jcef-cache").absolutePath
                builder.addJcefArgs(*CHROMIUM_ARGS.toTypedArray())
                builder.setAppHandler(object : MavenCefAppHandlerAdapter() {})
                _state.value = State.Ready(builder.build())
            } catch (e: Throwable) {
                Platform.logError("DesktopBrowser", "Chromium could not start", e)
                _state.value = State.Failed(e.message ?: e::class.java.simpleName)
            }
        }, "ideaz-jcef-init").apply { isDaemon = true }.start()
    }

    /**
     * A JetBrains Runtime with JCEF (what the Gradle toolchain provisions, and what
     * `:app:run` therefore uses) ships Chromium as its own `jcef` module. That module
     * owns the `org.cef` packages, so jcefmaven's copy cannot load next to it - and there
     * is nothing to download. Start the runtime's Chromium through its own config class,
     * by reflection since it is not on the compile classpath.
     */
    private fun startBundledJcef(): CefApp {
        _state.value = State.Preparing("Starting Chromium", -1f)
        val configClass = Class.forName("com.jetbrains.cef.JCefAppConfig")
        val config = configClass.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val args = (configClass.getMethod("getAppArgsAsList").invoke(config) as List<String>) + CHROMIUM_ARGS
        val settings = configClass.getMethod("getCefSettings").invoke(config) as org.cef.CefSettings
        settings.windowless_rendering_enabled = false
        settings.cache_path = File(desktopHome(), "jcef-cache").absolutePath
        CefApp.startup(args.toTypedArray())
        return CefApp.getInstance(args.toTypedArray(), settings)
    }

    // No GPU in most headless/remote sessions; the preview does not need one.
    // --no-sandbox: Chromium's sandbox refuses to start as root (containers, CI).
    private val CHROMIUM_ARGS = listOf("--disable-gpu", "--no-sandbox")

    private fun label(stage: EnumProgress): String = when (stage) {
        EnumProgress.LOCATING -> "Looking for the preview browser"
        EnumProgress.DOWNLOADING -> "Downloading Chromium for the preview (first run only)"
        EnumProgress.EXTRACTING -> "Unpacking Chromium"
        EnumProgress.INSTALL -> "Installing Chromium"
        EnumProgress.INITIALIZING -> "Starting Chromium"
        EnumProgress.INITIALIZED -> "Chromium ready"
    }

    private const val NATIVES_MIRROR =
        "https://maven-central.storage-download.googleapis.com/maven2/me/friwi/jcef-natives-{platform}/{tag}/jcef-natives-{platform}-{tag}.jar"

    fun dispose() {
        (_state.value as? State.Ready)?.app?.dispose()
    }
}
