package com.hereliesaz.ideaz.blood

/** Outcome of one command. [output] is stdout and stderr, interleaved. */
data class CommandResult(val exitCode: Int, val output: String) {
    val succeeded: Boolean get() = exitCode == 0
}

/**
 * Where IDEaz sends commands for an agent to run: The Aive's command bridge into
 * Termux, once it ships. No implementation exists here yet.
 *
 * [argv] is passed as a vector, never through a shell. Cancelling the calling
 * coroutine must stop the command.
 */
fun interface CommandBridge {
    suspend fun run(argv: List<String>, workingDir: String): CommandResult
}
