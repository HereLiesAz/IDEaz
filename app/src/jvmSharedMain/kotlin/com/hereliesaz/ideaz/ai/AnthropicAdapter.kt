package com.hereliesaz.ideaz.ai

import com.hereliesaz.ideaz.platform.Platform

import com.hereliesaz.ideaz.ai.AiEditApproval
import com.hereliesaz.ideaz.ai.AiEditApprovalRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody


class AnthropicAdapter(
    private val apiKey: String,
    private val tools: IdeTools,
    private val modelResolver: () -> String,
    private val httpClient: OkHttpClient = OpenAiCompatibleAdapter.sharedClient
) : ConversationalAiClient {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private var resolvedModel: String? = null

    override suspend fun chat(messages: List<ChatMessage>): String = withContext(Dispatchers.IO) {
        if (resolvedModel == null) {
            resolvedModel = modelResolver()
        }
        val currentModel = resolvedModel!!

        val history = messages.map { it.toAnthropicMessage() }.toMutableList()

        // Same checkpoint/review/approval contract GeminiAdapter and
        // OpenAiCompatibleAdapter use — see AiEditApproval's doc comment.
        var editCheckpoint: IdeEditCheckpoint? = null
        var expectedEditFingerprint: String? = null

        fun restorePendingEdit(): Boolean {
            val checkpoint = editCheckpoint ?: return true
            val fingerprint = expectedEditFingerprint ?: return false
            return runCatching { tools.restoreEditCheckpoint(checkpoint, fingerprint) }.isSuccess
        }

        fun complete(response: String): String {
            val checkpoint = editCheckpoint ?: return response
            val review = try {
                tools.reviewEdits(checkpoint)
            } catch (e: Exception) {
                val restored = restorePendingEdit()
                return if (restored) {
                    "Error: the edit could not be validated and was restored."
                } else {
                    "Error: the edit could not be validated or safely restored. Review project files."
                }
            }
            if (review.validationErrors.isNotEmpty()) {
                val restored = restorePendingEdit()
                return if (restored) {
                    "Error: the edit failed validation and was restored."
                } else {
                    "Error: the edit failed validation, but later file changes prevented automatic restore."
                }
            }
            if (review.changedFiles.isEmpty()) {
                runCatching { tools.discardEditCheckpoint(checkpoint) }
                return response
            }
            throw AiEditApprovalRequiredException(AiEditApproval(review, response, source = "Claude"))
        }

        fun dispatchMutatingTool(name: String, stringArgs: Map<String, String?>): String {
            return try {
                // Creating the checkpoint used to sit outside this try, so a snapshot
                // failure escaped as a raw exception instead of a clean tool result.
                val checkpoint = editCheckpoint
                    ?: tools.createEditCheckpoint("IDEaz: checkpoint before Claude edit").also { editCheckpoint = it }
                tools.captureToolEdit(checkpoint, name, stringArgs)
                expectedEditFingerprint = tools.reviewEdits(checkpoint).contentFingerprint
                    .also { tools.updateEditCheckpointFingerprint(checkpoint, it) }
                tools.markEditMutationStarted(checkpoint)
                dispatchIdeTool(name, stringArgs, tools).also {
                    expectedEditFingerprint = tools.reviewEdits(checkpoint).contentFingerprint
                        .also { fingerprint ->
                            tools.updateEditCheckpointFingerprint(checkpoint, fingerprint)
                            tools.markEditAwaitingReview(checkpoint)
                        }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                restorePendingEdit()
                "Error: could not complete $name: ${e.message}"
            }
        }

        var rounds = 0
        while (rounds < OpenAiCompatibleAdapter.MAX_TOOL_ROUNDS) {
            val response = try {
                postMessages(history, currentModel)
            } catch (e: CancellationException) {
                // A mutating tool call in an earlier round may have already
                // written to disk; without this, cancelling mid-loop left the
                // edit applied with no review card and an orphaned checkpoint.
                restorePendingEdit()
                throw e
            } catch (e: Exception) {
                // Same failure mode for a network/API error after a successful
                // write in an earlier round (a rate limit here is common).
                restorePendingEdit()
                // Quota / rate limit: the failover layer retries the same request elsewhere.
                if (e is ProviderQuotaException) throw e
                return@withContext "Error: Anthropic request failed: ${e.message}"
            }

            // An unexpected-but-2xx response shape (no "content" array) used to
            // return here directly, bypassing complete() entirely - if a mutating
            // tool already ran in an earlier round, the edit was left applied
            // with no review and an orphaned checkpoint.
            val contentArray = response["content"] as? JsonArray ?: run {
                restorePendingEdit()
                return@withContext "Error: unexpected response shape from $currentModel."
            }

            // Extract text and tool_use blocks
            var textContent = ""
            val toolUses = mutableListOf<JsonObject>()

            for (block in contentArray) {
                if (block !is JsonObject) continue
                when ((block["type"] as? JsonPrimitive)?.content) {
                    "text" -> textContent += (block["text"] as? JsonPrimitive)?.content.orEmpty()
                    "tool_use" -> toolUses.add(block)
                }
            }

            // Cut off at max_tokens: the last tool_use block's input can be
            // incomplete (a write_file without its content, half a patch), so
            // none of this turn's tool calls may run.
            val truncated = (response["stop_reason"] as? JsonPrimitive)?.contentOrNullSafe() == "max_tokens"
            if (truncated && toolUses.isNotEmpty()) {
                val restored = restorePendingEdit()
                return@withContext "Error: $currentModel's response hit the $MAX_RESPONSE_TOKENS-token limit " +
                    "mid tool call; nothing from it was applied" +
                    (if (restored) " and earlier edits were restored." else ", and earlier edits could not be restored.")
            }

            if (toolUses.isEmpty()) {
                val text = textContent.ifBlank { "No response from $currentModel." }
                return@withContext complete(
                    if (truncated) "$text\n\n(Response cut off at the $MAX_RESPONSE_TOKENS-token limit.)" else text
                )
            }

            // Echo assistant turn
            history.add(buildJsonObject {
                put("role", "assistant")
                put("content", contentArray)
            })

            val toolResults = mutableListOf<JsonObject>()
            for (call in toolUses) {
                val toolUseId = (call["id"] as? JsonPrimitive)?.content.orEmpty()
                val name = (call["name"] as? JsonPrimitive)?.content.orEmpty()
                val argsObj = call["input"] as? JsonObject ?: buildJsonObject {}

                val argMap = argsObj.entries.associate { (k, v) ->
                    k to (v as? JsonPrimitive)?.contentOrNullSafe()
                }

                // Slow, cancellable work (image generation) happens before the uncancellable edit.
                val prepared = try {
                    prepareIdeTool(name, argMap, tools)
                } catch (e: CancellationException) {
                    // A cancel during a long blood_check must not strand an earlier edit.
                    restorePendingEdit()
                    throw e
                }
                val output = if (name in IdeToolSchema.mutating) {
                    withContext(NonCancellable) { dispatchMutatingTool(name, prepared) }
                } else {
                    dispatchIdeTool(name, prepared, tools)
                }

                toolResults.add(buildJsonObject {
                    put("type", "tool_result")
                    put("tool_use_id", toolUseId)
                    put("content", output)
                })
            }

            history.add(buildJsonObject {
                put("role", "user")
                putJsonArray("content") {
                    toolResults.forEach { add(it) }
                }
            })

            rounds++
        }
        restorePendingEdit()
        "Error: Tool-use loop exceeded ${OpenAiCompatibleAdapter.MAX_TOOL_ROUNDS} rounds."
    }

    private fun postMessages(history: List<JsonObject>, currentModel: String): JsonObject {
        // Anthropic requires system prompt to be top-level, not in messages list.
        val systemMessages = history.filter { (it["role"] as? JsonPrimitive)?.content == "system" }
        val userAssistantMessages = history.filter { (it["role"] as? JsonPrimitive)?.content != "system" }
        
        val systemText = systemMessages.joinToString("\n") { 
            val content = it["content"]
            if (content is JsonPrimitive) content.content else content.toString() 
        }

        val body = buildJsonObject {
            put("model", currentModel)
            put("max_tokens", MAX_RESPONSE_TOKENS)
            if (systemText.isNotBlank()) {
                put("system", systemText)
            }
            putJsonArray("messages") { userAssistantMessages.forEach { add(it) } }
            putJsonArray("tools") {
                tools.specs.forEach { spec -> add(spec.toAnthropicTool()) }
            }
        }.toString()

        val request = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .addHeader("x-api-key", apiKey)
            .addHeader("anthropic-version", "2023-06-01")
            .addHeader("content-type", "application/json")
            .post(body.toRequestBody(jsonMediaType))
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) {
                val failure = "Anthropic call failed: HTTP ${resp.code}: ${text.take(500)}"
                // No in-place retry here, so any quota-class failure (short or long) switches provider.
                throw QuotaClassifier.toException(resp.code, text, resp.header("Retry-After"), failure)
                    ?: IllegalStateException(failure)
            }
            return OpenAiCompatibleAdapter.JSON.parseToJsonElement(text) as? JsonObject
                ?: error("Unexpected response shape from Anthropic: ${text.take(200)}")
        }
    }

    private fun ChatMessage.toAnthropicMessage(): JsonObject = buildJsonObject {
        // Map system role to user for now if we don't extract it, but we extract it in postMessages
        put("role", if (role == "system") "system" else if (role == "model" || role == "assistant") "assistant" else "user")
        
        val hasImage = parts.any { it is ChatPart.Image }
        if (!hasImage) {
            val text = parts.joinToString("\n") { part ->
                when (part) {
                    is ChatPart.Text -> part.text
                    is ChatPart.FileBlob -> "(file ${part.fileName ?: "[unnamed]"}: not forwarded to this provider)"
                    is ChatPart.Image -> ""
                }
            }
            put("content", text)
        } else {
            putJsonArray("content") {
                for (part in parts) {
                    when (part) {
                        is ChatPart.Text -> add(buildJsonObject {
                            put("type", "text")
                            put("text", part.text)
                        })
                        is ChatPart.Image -> {
                            val b64 = Platform.base64Encode(part.bytes)
                            add(buildJsonObject {
                                put("type", "image")
                                putJsonObject("source") {
                                    put("type", "base64")
                                    put("media_type", part.mimeType)
                                    put("data", b64)
                                }
                            })
                        }
                        is ChatPart.FileBlob -> add(buildJsonObject {
                            put("type", "text")
                            put("text", "(file ${part.fileName ?: "[unnamed]"}: not forwarded to this provider)")
                        })
                    }
                }
            }
        }
    }

    // JsonNull is a JsonPrimitive with isString == false and content == "null" -
    // without this explicit check, a JSON null argument value silently became
    // the literal string "null" instead of Kotlin null, both in chat display
    // and in AI-written file content.
    private fun JsonPrimitive.contentOrNullSafe(): String? = if (this is JsonNull) null else content

    private fun AiToolSpec.toAnthropicTool(): JsonElement = buildJsonObject {
        put("name", name)
        put("description", description)
        putJsonObject("input_schema") {
            put("type", "object")
            putJsonObject("properties") {
                params.forEach { param ->
                    putJsonObject(param.name) {
                        put("type", param.type)
                        put("description", param.description)
                    }
                }
            }
            putJsonArray("required") {
                params.filter { it.required }.forEach { add(JsonPrimitive(it.name)) }
            }
        }
    }

    companion object {
        // Anthropic's API requires max_tokens on every request; unlike the
        // OpenAI-compatible and Gemini adapters, there's no "leave it to the
        // provider's default" option. 4096 was an arbitrary, unbacked guess
        // - low enough to risk truncating a legitimately large write_file or
        // apply_patch tool call mid-generation, silently corrupting the
        // resulting edit. 8192 is safely supported across every current and
        // recent Claude model without a beta header, so it meaningfully cuts
        // that risk without any new failure mode.
        private const val MAX_RESPONSE_TOKENS = 8192
    }
}
