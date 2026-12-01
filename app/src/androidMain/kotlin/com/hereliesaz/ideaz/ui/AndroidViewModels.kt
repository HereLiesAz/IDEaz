package com.hereliesaz.ideaz.ui

import android.app.Application
import com.hereliesaz.ideaz.platform.androidPlatformServices
import com.hereliesaz.ideaz.platform.androidPlatformServicesFor
import com.hereliesaz.ideaz.utils.CredentialStore

/** Android construction: the shared ViewModel over [androidPlatformServices]. */
fun SettingsViewModel(application: Application): SettingsViewModel =
    SettingsViewModel(androidPlatformServicesFor(application))

/** Tests swap the Keystore for an in-memory [CredentialStore]. */
internal fun SettingsViewModel(application: Application, credentialStore: CredentialStore): SettingsViewModel =
    SettingsViewModel(androidPlatformServices(application, credentialStore))
