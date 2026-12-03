package com.hereliesaz.ideaz.azphalt

import com.hereliesaz.ideaz.platform.KeyValueStore
import com.hereliesaz.ideaz.platform.edit
import java.io.File

/**
 * Process-wide Azphalt store state. Installed LLMs, installed model metadata and publisher pins live in the same default
 * SharedPreferences [com.hereliesaz.ideaz.ui.SettingsViewModel] uses. [init] runs from
 * MainApplication; before it (e.g. in JVM unit tests) [llmsOrNull] is null and no store models exist.
 */
object AzphaltStore {
    @Volatile
    private var state: State? = null

    private class State(val kv: AzphaltKeyValueStore, modelsDir: File?) {
        val llms = InstalledLlmStore(kv)
        val pins = KeyValuePublisherPinStore(kv)
        val models: InstalledModelStore? = modelsDir?.let { KeyValueInstalledModelStore(kv, it) }
    }

    /** [modelsDir] is where installed model files live; without it the model store is unavailable. */
    fun init(prefs: KeyValueStore, modelsDir: File? = null) {
        if (state != null) return
        synchronized(this) {
            if (state == null) {
                state = State(SharedPreferencesKeyValueStore(prefs), modelsDir)
            }
        }
    }

    val llmsOrNull: InstalledLlmStore? get() = state?.llms

    val modelsOrNull: InstalledModelStore? get() = state?.models

    /** After [init] with a models directory: the installed on-device model store. */
    fun models(): InstalledModelStore =
        requireNotNull(state?.models) { "AzphaltStore.init was not called with a models directory" }

    /** After [init] with a models directory: the on-device model install service. */
    fun modelService(repositoryUrl: String = AZPHALT_STORE_URL): AzphaltModelStoreService {
        val s = requireNotNull(state) { "AzphaltStore.init was not called" }
        val models = requireNotNull(s.models) { "AzphaltStore.init was not called with a models directory" }
        return AzphaltModelStoreService(AzphaltRepositoryClient(repositoryUrl), AzphaltPackageVerifier(s.pins), models)
    }

    /** After [init]: the installed-model store. */
    fun llms(): InstalledLlmStore = requireNotNull(state) { "AzphaltStore.init was not called" }.llms

    /** After [init]: the store service. */
    fun service(repositoryUrl: String = AZPHALT_STORE_URL): AzphaltLlmStoreService {
        val s = requireNotNull(state) { "AzphaltStore.init was not called" }
        return AzphaltLlmStoreService(AzphaltRepositoryClient(repositoryUrl), AzphaltPackageVerifier(s.pins), s.llms)
    }

    fun llms(prefs: KeyValueStore): InstalledLlmStore {
        init(prefs)
        return requireNotNull(state).llms
    }

    fun service(prefs: KeyValueStore, repositoryUrl: String = AZPHALT_STORE_URL): AzphaltLlmStoreService {
        init(prefs)
        val s = requireNotNull(state)
        return AzphaltLlmStoreService(AzphaltRepositoryClient(repositoryUrl), AzphaltPackageVerifier(s.pins), s.llms)
    }
}

private class SharedPreferencesKeyValueStore(private val prefs: KeyValueStore) : AzphaltKeyValueStore {
    override fun getString(key: String): String? = prefs.getString(key, null)

    // commit, not apply: an install must be on disk before the UI reports it.
    override fun putString(key: String, value: String) = prefs.edit(commit = true) { putString(key, value) }
}
