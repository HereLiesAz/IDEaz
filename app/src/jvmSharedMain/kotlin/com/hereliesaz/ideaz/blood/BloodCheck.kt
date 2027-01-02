package com.hereliesaz.ideaz.blood

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

private const val TIMEOUT_MILLIS = 5 * 60_000L
private const val TAIL = 8_000

/** `blood check` as the AI sees it: the exit code and the end of the output, or "Error: ...". */
suspend fun BloodToolchain.checkReport(projectDir: File, onText: (String) -> Unit = {}): String = try {
    withTimeoutOrNull(TIMEOUT_MILLIS) { run(BloodAction.CHECK, projectDir, onText) }
        ?.let { "exit ${it.exitCode}\n${it.output.takeLast(TAIL)}" }
        ?: "Error: blood check did not finish."
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    "Error: ${e.message}"
}
