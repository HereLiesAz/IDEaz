package com.hereliesaz.ideaz.ai.aive

import android.content.Context
import com.hereliesaz.ideaz.ui.SettingsViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** Builds the [AiveTransport] IDEaz uses. */
object AiveTransports {
    fun create(context: Context, settings: SettingsViewModel): AiveTransport {
        val app = context.applicationContext
        return AiveTransportSelector(
            local = AiveRemoteClient(app),
            localInstalled = { AiveRemoteClient.installedPackage(app) != null },
            relayFactory = { AivePairingCode.parseOrNull(settings.getAivePairingCode())?.let { AiveRelayClient(it) } },
        )
    }
}

