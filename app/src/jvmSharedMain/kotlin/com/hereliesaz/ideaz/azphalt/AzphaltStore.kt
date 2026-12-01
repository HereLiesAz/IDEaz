package com.hereliesaz.ideaz.azphalt

import com.hereliesaz.ideaz.platform.KeyValueStore
import com.hereliesaz.ideaz.platform.edit

/**
 * Process-wide Azphalt store state. Installed LLMs and publisher pins live in the same default
 * SharedPreferences [com.hereliesaz.ideaz.ui.SettingsViewModel] uses. [init] runs from
 * MainApplication; before it (e.g. in JVM unit tests) [llmsOrNull] is null and no store models exist.
 */
object AzphaltStore {
    @Volatile
    private var state: State? = null

    private class State(val kv: AzphaltKeyValueStore) {
        val llms = InstalledLlmStore(kv)
        val pins = KeyValuePublisherPinStore(kv)
    }

    fun init(prefs: KeyValueStore) {
        if (state != null) return
        synchronized(this) {
            if (state == null) {
                state = State(SharedPreferencesKeyValueStore(prefs))
            }
        }
    }

    val llmsOrNull: InstalledLlmStore? get() = state?.llms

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
