package com.hereliesaz.ideaz.platform

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.hereliesaz.ideaz.blood.CommandBridge
import com.hereliesaz.ideaz.blood.ShellLauncher
import com.hereliesaz.ideaz.blood.TermuxBridge
import java.io.IOException

private const val TERMUX = "com.termux"
private const val PERMISSION = "com.termux.permission.RUN_COMMAND"

/** The bridge, in builds whose manifest asks for Termux's permission (debug and release, not play). */
fun termuxBridgeOrNull(context: Context): CommandBridge? {
    val requested = context.packageManager
        .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        .requestedPermissions.orEmpty()
    return if (PERMISSION in requested) TermuxBridge(
        termuxLauncher(context.applicationContext),
        TermuxReturnFolder(context.applicationContext),
    ) else null
}

/** https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent */
private fun termuxLauncher(context: Context) = ShellLauncher { script, args ->
    if (context.checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED) {
        throw IOException(
            "Grant \"Run commands in Termux\": Android Settings > Apps > IDEaz > Permissions > Additional permissions."
        )
    }
    val intent = Intent("com.termux.RUN_COMMAND")
        .setClassName(TERMUX, "com.termux.app.RunCommandService")
        .putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
        .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", (listOf("-c", script, "ideaz-bridge") + args).toTypedArray())
        .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
    val started = try {
        context.startForegroundService(intent)
    } catch (e: RuntimeException) {
        throw IOException("Could not reach Termux: ${e.message}", e)
    }
    if (started == null) throw IOException("Termux is not installed.")
}
