package com.hereliesaz.ideaz.blood

import kotlinx.coroutines.channels.ReceiveChannel

/** Outcome of one command. [output] is stdout and stderr, interleaved (the last [MAX_OUTPUT] chars). */
data class CommandResult(val exitCode: Int, val output: String) {
    val succeeded: Boolean get() = exitCode == 0

    companion object {
        const val MAX_OUTPUT = 100_000
    }
}

/**
 * Where IDEaz sends commands to run. [TermuxBridge] is the implementation.
 *
 * [argv] is passed as a vector, never spliced into a shell script. [onText] receives output as it
 * arrives, off the main thread. Text sent to [input] reaches the command's stdin; with no [input] it
 * sees end of file. Cancelling the calling coroutine stops the command.
 */
fun interface CommandBridge {
    suspend fun run(
        argv: List<String>,
        workingDir: String,
        onText: (String) -> Unit,
        input: ReceiveChannel<String>?,
    ): CommandResult
}
