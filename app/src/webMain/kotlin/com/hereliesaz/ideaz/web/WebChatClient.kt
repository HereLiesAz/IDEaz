package com.hereliesaz.ideaz.web

import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess

/**
 * Minimal, non-streaming OpenAI-compatible chat over Ktor's fetch engine.
 *
 * Every request goes through [RelayRouter]: CORS-capable hosts directly, the
 * rest through the user's relay, and nothing at all when neither applies.
 */
class WebChatClient(private val http: HttpClient = HttpClient(Js)) {

    suspend fun complete(
        model: WebChatModel,
        messages: List<ChatMessage>,
        apiKey: String?,
        router: RelayRouter,
        relayToken: String? = null,
    ): Result<String> {
        val target = model.baseUrl.trimEnd('/') + "/chat/completions"
        val url = router.route(target) ?: return Result.failure(
            IllegalStateException(
                "${hostOf(target)} does not allow browser (CORS) requests. Set a relay URL in Settings " +
                    "(see relay/README.md), or pick a model marked direct.",
            ),
        )
        if (model.keyName != null && apiKey.isNullOrBlank()) {
            return Result.failure(IllegalStateException("${model.label} needs an API key (Settings)."))
        }
        return try {
            val response = http.post(url) {
                contentType(ContentType.Application.Json)
                if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey")
                if (router.isRelayed(url) && !relayToken.isNullOrBlank()) header(RelayRouter.TOKEN_HEADER, relayToken)
                setBody(WebChatProtocol.requestBody(model, messages))
            }
            val body = response.bodyAsText()
            if (!response.status.isSuccess()) {
                Result.failure(IllegalStateException("HTTP ${response.status.value} from ${hostOf(url)}: ${body.take(300)}"))
            } else {
                WebChatProtocol.parseReply(body)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // fetch() rejects with an opaque TypeError on CORS refusals and network
            // failures alike; the browser deliberately does not say which.
            Result.failure(IllegalStateException("Request to ${hostOf(url)} failed (CORS or network): ${e.message}", e))
        }
    }

    /** True when [model] can be reached with the current relay setting. */
    fun reachable(model: WebChatModel, router: RelayRouter): Boolean =
        router.route(model.baseUrl.trimEnd('/') + "/chat/completions") != null

    private fun hostOf(url: String) = RelayRouter.split(url)?.first ?: url
}
