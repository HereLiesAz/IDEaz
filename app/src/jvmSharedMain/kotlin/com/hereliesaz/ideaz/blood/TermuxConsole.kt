package com.hereliesaz.ideaz.blood

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val ANSI = Regex("\u001B\\[[0-?]*[ -/]*[@-~]")

/** The typed side of the bridge: one command at a time, its text shown as it arrives. */
class TermuxConsole(
    private val bridge: CommandBridge,
    private val scope: CoroutineScope,
    /** Called after a successful `blood build`, when its output may have come back. */
    private val onBuilt: () -> Unit = {},
) {

    private val _text = MutableStateFlow("")
    val text = _text.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running = _running.asStateFlow()

    private var job: Job? = null
    private var input: Channel<String>? = null

    /** A new command when idle; a line of stdin while one runs. */
    fun submit(line: String, workingDir: String) {
        input?.let {
            if (_running.value) {
                append("$line\n")
                it.trySend("$line\n")
                return
            }
        }
        if (line.isBlank()) return
        // The person typed a shell line, so a shell is what reads it.
        start("$ $line") { input -> bridge.run(listOf("bash", "-lc", line), workingDir, ::append, input) }
    }

    /** Installs `blood` if this device lacks it. */
    fun setUpBlood() = start("$ blood setup") { BloodToolchain(bridge).ensureInstalled("", ::append) }

    fun blood(action: BloodAction, projectDir: String) = start("$ blood ${action.verb}") { input ->
        bridge.run(listOf("blood", action.verb), projectDir, ::append, input)
            .also { if (action == BloodAction.BUILD && it.succeeded) onBuilt() }
    }

    /** One at a time: ignored while something runs. */
    private fun start(title: String, command: suspend (Channel<String>) -> CommandResult) {
        if (_running.value) return
        val channel = Channel<String>(Channel.UNLIMITED)
        input = channel
        _running.value = true
        append("$title\n")
        job = scope.launch {
            try {
                val result = command(channel)
                append("[exit ${result.exitCode}]\n")
            } catch (e: CancellationException) {
                append("[stopped]\n")
                throw e
            } catch (e: Exception) {
                append("${e.message}\n")
            } finally {
                channel.close()
                _running.value = false
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    fun clear() {
        _text.value = ""
    }

    private fun append(chunk: String) {
        _text.update { (it + chunk.replace(ANSI, "")).takeLast(CommandResult.MAX_OUTPUT) }
    }
}
