package com.hereliesaz.ideaz.ai

import com.hereliesaz.ideaz.ai.aive.AiveAdapter
import com.hereliesaz.ideaz.ai.aive.AiveTransport
import com.hereliesaz.ideaz.ui.AiModel
import com.hereliesaz.ideaz.ui.AiModels
import com.hereliesaz.ideaz.ui.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Maps a registered [AiModel] to a concrete [ConversationalAiClient].
 *
 * Play builds use only documented provider APIs. GitHub builds may additionally
 * route the Gemini assignment through the installed Gemini app; when an AI
 * Studio key exists the API client is retained as an automatic fallback.
 *
 * The OpenAI-compatible and Anthropic adapters are plain OkHttp and live here.
 * What only one target has - the google-genai Gemini SDK, the installed-Gemini
 * bridge, the Binder route to The Aive, the hidden-WebView Google AI Mode - comes
 * from [AiPlatform], which `settings.platform.ai` supplies per target.
 */
object AiAdapterFactory {

    fun create(
        model: AiModel,
        tools: IdeTools,
        settings: SettingsViewModel,
    ): ConversationalAiClient? {
        val appName = settings.getAppName()?.takeIf { it.isNotBlank() } ?: "this project"
        val platform = settings.platform.ai

        platform.createSpecial(model, tools, settings, appName)?.let { return it }

        if (model.id == AiModels.GOOGLE_AI_MODE) {
            // Needs a hidden browser this target does not have.
            return null
        }

        if (model.id == AiModels.THE_AIVE) {
            // The Aive injects no repo preamble of its own; AiveAdapter sends a project snapshot.
            return AiveAdapter(platform.aive(settings), tools)
        }

        val base = createRaw(model, tools, settings) ?: return null
        return RepoAwareClient(base, tools, appName)
    }

    /**
     * Wraps [existing] (the client already built for [model]) so a quota or rate-limit failure
     * moves the same request to the next provider: keyless ones first, then any the user has a
     * key for, skipping providers cooling down. Each is tried at most once per request.
     */
    fun withFailover(
        model: AiModel,
        existing: ConversationalAiClient,
        tools: IdeTools,
        settings: SettingsViewModel,
        needsImages: Boolean,
        onSwitch: (String) -> Unit,
    ): FailoverClient {
        val catalog = AiModels.defaultRanking.map { m ->
            FailoverCandidate(
                id = m.id,
                label = m.displayName,
                keyless = m.keyless,
                usable = m.keyless || (m.providerKey.isNotEmpty() && !settings.getApiKey(m.providerKey).isNullOrBlank()),
                supportsImages = m.supportsImages,
                rateLimit = m.rateLimit,
            )
        }
        return FailoverClient(
            order = ProviderFailover.order(model.id, catalog, needsImages),
            clientFor = { candidate ->
                if (candidate.id == model.id) existing
                else AiModels.findById(candidate.id)?.let { create(it, tools, settings) }
            },
            cooldowns = ProviderCooldowns.process,
            onSwitch = onSwitch,
        )
    }

    private fun createRaw(
        model: AiModel,
        tools: IdeTools,
        settings: SettingsViewModel,
    ): ConversationalAiClient? {
        val key = model.providerKey.takeIf { it.isNotEmpty() }?.let { settings.getApiKey(it) }.orEmpty()
        if (key.isBlank() && !model.keyless) return null
        val wireModel = settings.getWireModelOverride(model.id) ?: model.defaultWireModel

        return when (model.id) {
            AiModels.GEMINI_FLASH -> settings.platform.ai.geminiApi(key, tools, wireModel)
            AiModels.ANTHROPIC_CLAUDE -> AnthropicAdapter(key, tools, { wireModel })
            AiModels.OPENAI_GPT4O -> openAiCompat("https://api.openai.com/v1", key, wireModel, tools)
            AiModels.DEEPSEEK_CODER -> openAiCompat("https://api.deepseek.com", key, wireModel, tools)
            AiModels.GROQ_LLAMA -> openAiCompat("https://api.groq.com/openai/v1", key, wireModel, tools)
            AiModels.CEREBRAS_LLAMA -> openAiCompat("https://api.cerebras.ai/v1", key, wireModel, tools)
            AiModels.HF_INFERENCE -> openAiCompat("https://router.huggingface.co/v1", key, wireModel, tools)
            AiModels.MISTRAL_SMALL -> openAiCompat("https://api.mistral.ai/v1", key, wireModel, tools)
            AiModels.KILO_FREE -> openAiCompat("https://api.kilo.ai/api/gateway", key, wireModel, tools)
            AiModels.LLM7_DEFAULT -> openAiCompat("https://api.llm7.io/v1", key, wireModel, tools)
            AiModels.OVHCLOUD_FREE -> openAiCompat("https://oai.endpoints.kepler.ai.cloud.ovh.net/v1", key, wireModel, tools)
            // Installed from the Azphalt store: the signed manifest's HTTPS endpoint, over openai-chat.
            // An A2A agent or a sandbox model is called as a remote one, with no IDEaz tools; the rest over openai-chat.
            else -> com.hereliesaz.ideaz.azphalt.AzphaltStore.llmsOrNull?.byProviderId(model.id)?.takeUnless { it.revoked }
                ?.let {
                    when {
                        it.isAgent -> A2aAdapter(it.baseUrl, it.agentCardUrl.orEmpty(), key)
                        it.isSandbox -> sandboxClient(it, settings)
                        else -> openAiCompat(it.baseUrl, key, wireModel, tools)
                    }
                }
        }
    }

    /**
     * A sandbox model runs in the user's own private GitHub repository, so it needs their GitHub
     * token from Settings; without one there is nothing to dispatch with and no client is built.
     */
    private fun sandboxClient(
        llm: com.hereliesaz.ideaz.azphalt.InstalledStoreLlm,
        settings: SettingsViewModel,
    ): ConversationalAiClient? {
        val install = llm.sandbox ?: return null
        val token = settings.getGithubToken()?.takeIf { it.isNotBlank() } ?: return null
        return SandboxLlmAdapter(install, com.hereliesaz.ideaz.azphalt.OkHttpSandboxGitHub(token))
    }

    private fun openAiCompat(
        baseUrl: String,
        apiKey: String,
        wireModel: String,
        tools: IdeTools,
    ): ConversationalAiClient = OpenAiCompatibleAdapter(
        baseUrl = baseUrl,
        apiKey = apiKey,
        modelResolver = { wireModel },
        tools = tools,
    )
}

/**
 * The AI providers only one target can reach. Android: the google-genai SDK, the
 * installed-Gemini bridge, Binder to The Aive, Google AI Mode in a hidden WebView.
 * Desktop: Gemini over Google's OpenAI-compatible endpoint, The Aive over the relay.
 */
interface AiPlatform {
    /**
     * A client for [model] that this target builds its own way (already wrapped in the repo
     * preamble where it wants one), or null to let [AiAdapterFactory] build the portable one.
     */
    fun createSpecial(model: AiModel, tools: IdeTools, settings: SettingsViewModel, appName: String): ConversationalAiClient?

    /** Gemini through an AI Studio key. */
    fun geminiApi(apiKey: String, tools: IdeTools, wireModel: String): ConversationalAiClient

    /** The route to The Aive: local Binder and/or relay. */
    fun aive(settings: SettingsViewModel): AiveTransport
}

/** Gemini's OpenAI-compatible endpoint: the google-genai SDK is Android-only here. */
const val GEMINI_OPENAI_COMPAT_URL = "https://generativelanguage.googleapis.com/v1beta/openai"

class RepoAwareClient(
    private val delegate: ConversationalAiClient,
    private val tools: IdeTools,
    private val appName: String,
) : ConversationalAiClient {
    override suspend fun chat(messages: List<ChatMessage>): String {
        val preamble = withContext(Dispatchers.IO) {
            AiRepoContext.systemPreamble(appName, tools.repoMap())
        }
        val enriched = if (messages.isEmpty()) {
            listOf(ChatMessage("user", preamble))
        } else {
            val firstUser = messages.indexOfFirst { it.role == "user" }
            if (firstUser == -1) {
                listOf(ChatMessage("user", preamble)) + messages
            } else {
                messages.mapIndexed { i, m ->
                    if (i == firstUser) {
                        ChatMessage(m.role, listOf(ChatPart.Text(preamble + "\n\n")) + m.parts)
                    } else m
                }
            }
        }
        return delegate.chat(enriched)
    }
}

object AiRepoContext {
    fun systemPreamble(appName: String, repoMap: String): String = """
        You are an expert AI pair-programmer embedded in IDEaz, a visual IDE. You are
        helping the user build their web project "$appName". The full project source is
        available to you.

        HOW THE PROJECT RUNS: IDEaz mounts the working tree in a WebView and transpiles
        JSX/TS in the browser with Babel. There is no build step and no dev server —
        what is on disk is what renders, so your edits take effect on the next reload.
        Do not add a bundler step or expect one to run. Bare specifiers (react,
        react-dom, and the common ecosystem libraries) resolve through a bundled import
        map; adding a dependency to package.json does not make it importable.

        HOW THE USER TALKS TO YOU: IDEaz renders their project live. The user taps an
        element in that running preview and then types a request about it. When they
        do, their message is prefixed with an ELEMENT CONTEXT block describing exactly
        what they tapped. That block may carry a `source` field naming the file and
        line the element was produced from — when it does, that is the authoritative
        place to make the change. Go straight there and read it; do not search for it.
        When there is no `source` field, use the selector and surrounding HTML to work
        out which file renders that element.

        Before changing anything, STUDY THE PROJECT so your help fits how it is built:
        - Read the relevant files with read_file and list_files. The tree below is your
          starting map.
        - Follow the existing language, framework, and conventions.
        - Make focused, idiomatic edits, then briefly say what you changed and why.

        Project file tree:
        $repoMap
    """.trimIndent()
}
