package com.hereliesaz.ideaz

import android.app.Application
import kotlinx.coroutines.launch
import com.hereliesaz.ideaz.ui.MainViewModel
import com.hereliesaz.ideaz.ui.SettingsViewModel

class MainApplication : Application() {

    lateinit var mainViewModel: MainViewModel
        private set

    override fun onCreate() {
        super.onCreate()
        // Before any ViewModel: AiModels reads installed store models from it.
        val platform = com.hereliesaz.ideaz.platform.androidPlatformServicesFor(this)
        // Dot-named so neither the project scan nor a data backup mistakes model weights for a project.
        com.hereliesaz.ideaz.azphalt.AzphaltStore.init(platform.prefs, java.io.File(platform.dirs.filesDir, ".azphalt-models"))
        recheckStoreRevocations(platform.prefs)

        val settingsViewModel = SettingsViewModel(platform)
        mainViewModel = MainViewModel(settingsViewModel)
    }

    /** Switches off installed store models revoked since install. Offline or failing: nothing changes. */
    private fun recheckStoreRevocations(prefs: com.hereliesaz.ideaz.platform.KeyValueStore) {
        val store = com.hereliesaz.ideaz.azphalt.AzphaltStore
        if (store.llms(prefs).all().isEmpty()) return
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { store.service(prefs).recheckRevocations() }
        }
    }

    override fun onTerminate() {
        // Best-effort only: the platform guarantees onTerminate() is never
        // called on a real device, only in the emulator/test harness. This
        // ViewModel is intentionally Application-scoped (constructed once
        // above, never through a ViewModelStore), so its onCleared() - which
        // unregisters SystemEventDelegate's broadcast receivers and stops the
        // file observer - was otherwise completely unreachable. Real teardown
        // still happens the same way every process-scoped resource does: the
        // OS reclaims it at process death.
        mainViewModel.releaseResources()
        super.onTerminate()
    }
}
