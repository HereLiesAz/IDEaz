package com.hereliesaz.ideaz.ai

import com.hereliesaz.ideaz.azphalt.a2aOriginOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * A remote A2A agent installed from an Azphalt `kind: "llm"` package (`a2a-jsonrpc`). It is an
 * agent, not a model: it has no tools of IDEaz's to call and edits nothing here. Each call fetches
 * the agent's *current* Agent Card and refuses to send anything unless the live JSON-RPC endpoint
 * is still on the origin the signed package named (azphalt spec/llm.md, "Direct A2A agents").
 *
 * Redirects are not followed: a redirect is how a card or endpoint would leave the signed origin.
 *
 * @param baseUrl the signed package's agent URL (a plain https origin URL).
 * @param agentCardUrl the signed package's Agent Card URL, on the same origin.
 * @param apiKey bearer key from Settings, or empty.
 */
class A2aAdapter(
    private val baseUrl: String,
    private val agentCardUrl: String,
    private val apiKey: String,
    private val httpClient: OkHttpClient = client,
    /** Gap between task polls and the polling budget; tests shrink both. */
    private val pollIntervalMs: Long = POLL_INTERVAL_MS,
    private val maxPolls: Int = MAX_POLLS,
) : ConversationalAiClient {

    override suspend fun chat(messages: List<ChatMessage>): String = withContext(Dispatchers.IO) {
        val origin = requireNotNull(a2aOriginOf(baseUrl)) { "Agent URL is not a plain https origin" }
        val card = fetchJson(agentCardUrl, origin, post = null)
        val endpoint = A2aProtocol.endpointFrom(card, baseUrl, origin)
        A2aProtocol.requireCredentialsIfDeclared(card, apiKey)

        val id = UUID.randomUUID().toString()
        val reply = fetchJson(
            endpoint, origin,
            post = A2aProtocol.sendRequest(id, UUID.randomUUID().toString(), A2aProtocol.transcript(messages)),
        )
        var outcome = A2aProtocol.parseResult(reply)
        var polls = 0
        while (outcome is A2aOutcome.Pending) {
            check(polls++ < maxPolls) { "The agent did not finish in time" }
            delay(pollIntervalMs)
            outcome = A2aProtocol.parseResult(
                fetchJson(endpoint, origin, post = A2aProtocol.getTaskRequest(UUID.randomUUID().toString(), outcome.taskId)),
            )
        }
        when (outcome) {
            is A2aOutcome.Text -> outcome.text
            is A2aOutcome.Failed -> error("The agent failed: ${outcome.reason}")
            is A2aOutcome.Pending -> error("unreachable")
        }
    }

    /** GET [url], or POST [post] to it; the response must be JSON, on [origin], and at most [MAX_BYTES]. */
    private fun fetchJson(url: String, origin: String, post: JsonObject?): JsonObject {
        require(a2aOriginOf(url) == origin) { "Refusing to contact $url: it is not on the agent's signed origin" }
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        if (apiKey.isNotBlank()) builder.header("Authorization", "Bearer $apiKey")
        if (post != null) builder.post(post.toString().toRequestBody(JSON_MEDIA))
        httpClient.newCall(builder.build()).execute().use { response ->
            if (response.isRedirect) error("The agent redirected the request; refusing to follow it off the signed origin")
            if (!response.isSuccessful) error("The agent answered HTTP ${response.code}")
            val body = response.body ?: error("The agent sent no body")
            val source = body.source()
            source.request(MAX_BYTES + 1)
            check(source.buffer.size <= MAX_BYTES) { "The agent's response is larger than ${MAX_BYTES / 1024} KB" }
            return A2aProtocol.parseObject(source.buffer.readUtf8())
        }
    }

    companion object {
        const val POLL_INTERVAL_MS = 1_000L
        const val MAX_POLLS = 120
        const val MAX_BYTES = 2L * 1024 * 1024
        private val JSON_MEDIA = "application/json".toMediaType()
        internal val client: OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.MINUTES)
            .callTimeout(3, TimeUnit.MINUTES)
            .build()
    }
}

/** What one JSON-RPC reply means. */
sealed interface A2aOutcome {
    /** The agent's answer (or its question back, for an input-required task). */
    data class Text(val text: String) : A2aOutcome

    /** A task that is still running: poll `tasks/get` for [taskId]. */
    data class Pending(val taskId: String) : A2aOutcome

    data class Failed(val reason: String) : A2aOutcome
}

/** The wire half of [A2aAdapter], pure so it can be tested. Every reply field is untrusted text. */
internal object A2aProtocol {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseObject(text: String): JsonObject =
        (runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject)
            ?: error("The agent did not send a JSON object")

    /**
     * The live JSON-RPC endpoint: the card's `url`, else [baseUrl]. It must be on [origin] (the signed
     * package's), or the card has moved the agent and nothing is sent.
     */
    fun endpointFrom(card: JsonObject, baseUrl: String, origin: String): String {
        val declared = (card["url"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) ?: baseUrl
        require(a2aOriginOf(declared) == origin) {
            "The agent card now points at $declared, off the signed origin $origin; refusing to send anything"
        }
        return declared
    }

    /** A card that declares security requirements cannot be called without a key. */
    fun requireCredentialsIfDeclared(card: JsonObject, apiKey: String) {
        val security = card["security"] as? JsonArray
        val schemes = card["securitySchemes"] as? JsonObject
        if (apiKey.isBlank() && ((security != null && security.isNotEmpty()) || (schemes != null && schemes.isNotEmpty()))) {
            error("The agent requires credentials: add a key for it in Settings")
        }
    }

    /** A2A's `message/send` takes one message, so earlier turns ride along as a labelled transcript. */
    fun transcript(messages: List<ChatMessage>): String {
        val turns = messages.mapNotNull { m ->
            val text = m.parts.filterIsInstance<ChatPart.Text>().joinToString("\n") { it.text }.trim()
            if (text.isEmpty()) null else m.role to text
        }
        return when (turns.size) {
            0 -> error("Nothing to send to the agent")
            1 -> turns[0].second
            else -> turns.dropLast(1).joinToString("\n\n") { (role, text) -> "${if (role == "user") "User" else "Assistant"}: $text" } +
                "\n\nUser: ${turns.last().second}"
        }
    }

    fun sendRequest(id: String, messageId: String, text: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", "message/send")
        putJsonObject("params") {
            putJsonObject("message") {
                put("kind", "message")
                put("messageId", messageId)
                put("role", "user")
                putJsonArray("parts") {
                    add(buildJsonObject { put("kind", "text"); put("text", text) })
                }
            }
        }
    }

    fun getTaskRequest(id: String, taskId: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", "tasks/get")
        putJsonObject("params") { put("id", taskId) }
    }

    private val TERMINAL_FAILURES = setOf("failed", "canceled", "cancelled", "rejected")
    private val RUNNING = setOf("submitted", "working")

    fun parseResult(reply: JsonObject): A2aOutcome {
        (reply["error"] as? JsonObject)?.let { err ->
            return A2aOutcome.Failed((err["message"] as? JsonPrimitive)?.contentOrNull ?: "JSON-RPC error")
        }
        val result = reply["result"] as? JsonObject ?: return A2aOutcome.Failed("the reply has no result")
        if ((result["kind"] as? JsonPrimitive)?.contentOrNull != "task" && result["status"] == null) {
            return textOutcome(partsText(result["parts"]), "the message has no text")
        }
        val state = ((result["status"] as? JsonObject)?.get("state") as? JsonPrimitive)?.contentOrNull.orEmpty()
        val statusText = partsText(((result["status"] as? JsonObject)?.get("message") as? JsonObject)?.get("parts"))
        return when {
            state in RUNNING -> A2aOutcome.Pending(
                (result["id"] as? JsonPrimitive)?.contentOrNull ?: return A2aOutcome.Failed("the task has no id"),
            )
            state in TERMINAL_FAILURES -> A2aOutcome.Failed(statusText.ifBlank { state })
            else -> {
                val artifacts = (result["artifacts"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonObject)?.get("parts") }
                    .joinToString("\n") { partsText(it) }
                    .trim()
                textOutcome(artifacts.ifBlank { statusText }, "the task finished with no text")
            }
        }
    }

    private fun textOutcome(text: String, whenEmpty: String): A2aOutcome =
        if (text.isBlank()) A2aOutcome.Failed(whenEmpty) else A2aOutcome.Text(text)

    /** The text parts of an A2A `parts` array; files and data parts are ignored. */
    fun partsText(parts: JsonElement?): String =
        (parts as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.takeIf { p -> (p["kind"] as? JsonPrimitive)?.contentOrNull in setOf("text", null) }?.get("text") }
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .joinToString("\n")
            .trim()
}
