package com.hereliesaz.ideaz.blood

import java.io.File

/** The `blood` verbs IDEaz runs. Nothing else reaches the bridge from here. */
enum class BloodAction(val verb: String) {
    CHECK("check"), LINT("lint"), TEST("test"), BUILD("build"), RUN("run")
}

/**
 * Blood through a [CommandBridge]. The Termux package comes from TUR and is
 * built for aarch64 only.
 */
class BloodToolchain(private val bridge: CommandBridge) {

    /**
     * Installs `blood` if it is missing. Returns the first failing step's result,
     * or a successful one when `blood` is ready.
     */
    suspend fun ensureInstalled(workingDir: String, onText: (String) -> Unit = {}): CommandResult {
        val arch = bridge.run(listOf("uname", "-m"), workingDir, onText, null)
        if (!arch.succeeded) return arch
        if (arch.output.trim() != SUPPORTED_ARCH) {
            val message = "Blood needs $SUPPORTED_ARCH; this device is ${arch.output.trim()}."
            onText("$message\n")
            return CommandResult(1, message)
        }
        val present = bridge.run(listOf("blood", "--version"), workingDir, onText, null)
        if (present.succeeded) return present
        var last = present
        for (step in INSTALL_STEPS) {
            last = bridge.run(step, workingDir, onText, null)
            if (!last.succeeded) break
        }
        return last
    }

    suspend fun run(action: BloodAction, projectDir: File, onText: (String) -> Unit = {}): CommandResult =
        bridge.run(listOf("blood", action.verb), projectDir.absolutePath, onText, null)

    private companion object {
        const val SUPPORTED_ARCH = "aarch64"
        val INSTALL_STEPS = listOf(
            listOf("pkg", "install", "-y", "tur-repo"),
            listOf("pkg", "install", "-y", "blood"),
        )
    }
}
