package com.hereliesaz.ideaz.ai

import com.hereliesaz.ideaz.azphalt.LlmInstall
import com.hereliesaz.ideaz.azphalt.LlmResult
import com.hereliesaz.ideaz.azphalt.LlmTask
import com.hereliesaz.ideaz.azphalt.LlmTurnMessage
import com.hereliesaz.ideaz.azphalt.SandboxGitHub
import com.hereliesaz.ideaz.azphalt.SandboxGitHubException
import com.hereliesaz.ideaz.azphalt.SandboxLlmHost
import com.hereliesaz.ideaz.azphalt.SandboxProtocol
import com.hereliesaz.ideaz.azphalt.SandboxRunRequest
import java.io.IOException

/**
 * An open-weights model installed from an Azphalt `sandbox-weights` package, run by dispatching its
 * runner workflow in the user's private GitHub repository (`github-actions-runner`). Like
 * [A2aAdapter] it is a remote model, not an IDEaz agent: it has none of IDEaz's tools and edits
 * nothing here, and what it sends back is untrusted text.
 *
 * Nothing is marked as untrusted material, so no session key is sent (the spec says to omit it when
 * nothing is tagged); IDEaz hands the model the conversation and shows its answer as text.
 *
 * A run is slow (a CPU runner, a cold model), so the dispatch happens once and the run is then
 * followed by its correlation id, which survives a dropped connection: a network blip while
 * polling resumes the same run instead of starting a second one.
 */
class SandboxLlmAdapter(
    private val install: LlmInstall,
    github: SandboxGitHub,
    private val host: SandboxLlmHost = SandboxLlmHost(github),
    /** How many times a dropped connection while following the run is retried. */
    private val maxResumes: Int = MAX_RESUMES,
    private val maxTokens: Int? = null,
) : ConversationalAiClient {

    override suspend fun chat(messages: List<ChatMessage>): String {
        val task = LlmTask(
            correlationId = SandboxProtocol.newCorrelationId(),
            messages = SandboxChat.turns(messages),
            maxTokens = maxTokens,
        )
        // A failed dispatch propagates: nothing was started, so there is no run to follow.
        host.dispatch(install, task)
        var failures = 0
        while (true) {
            try {
                return SandboxChat.textOf(host.run(SandboxRunRequest(install, task, resume = true)))
            } catch (e: IOException) {
                if (++failures > maxResumes) throw e
            } catch (e: SandboxGitHubException) {
                // A 5xx is GitHub's, not the run's; anything else (bad token, missing repo) will not heal.
                if (e.status < 500 || ++failures > maxResumes) throw e
            }
        }
    }

    companion object {
        const val MAX_RESUMES = 3
    }
}

/** The pure half of [SandboxLlmAdapter]. */
internal object SandboxChat {
    private const val MAX_FAILURE_CHARS = 500

    /** IDEaz roles to the runner's: `model` is `assistant`. Turns with no text are dropped. */
    fun turns(messages: List<ChatMessage>): List<LlmTurnMessage> {
        val turns = messages.mapNotNull { m ->
            val text = m.content.trim()
            if (text.isEmpty()) return@mapNotNull null
            val role = when (m.role) {
                "user" -> "user"
                "model", "assistant" -> "assistant"
                "system" -> "system"
                else -> error("Unsupported ChatMessage role '${m.role}'.")
            }
            LlmTurnMessage(role, text)
        }
        check(turns.isNotEmpty()) { "Nothing to send to the model" }
        return turns
    }

    /** The reply text of a finished run, or the failure as an exception. Every field is untrusted. */
    fun textOf(result: LlmResult): String {
        if (!result.completed) error("The sandbox run failed: ${result.message.take(MAX_FAILURE_CHARS)}")
        return result.text?.takeIf(String::isNotBlank)
            ?: error("The sandbox run finished without any text: ${result.message.take(MAX_FAILURE_CHARS)}")
    }
}
