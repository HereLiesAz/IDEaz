package com.hereliesaz.ideaz.web

/**
 * Decides how a browser build reaches a remote URL.
 *
 * A browser can only call hosts that answer CORS. Some AI APIs do (OpenAI, Groq,
 * LLM7, OVHcloud at the time of writing); others do not, and GitHub's git
 * smart-HTTP never does. Those go through the user's own Cloudflare Worker
 * (`relay/`), which forwards `https://<relay>/<host>/<path>` to
 * `https://<host>/<path>` for an allow-listed set of hosts.
 *
 * With no relay configured (the default) only [corsCapableHosts] are reachable,
 * and [route] returns null for everything else so the caller can say why.
 */
class RelayRouter(
    relayBaseUrl: String?,
    private val corsCapableHosts: Set<String> = DEFAULT_CORS_CAPABLE,
) {
    private val relay: String? = relayBaseUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }

    val hasRelay: Boolean get() = relay != null

    /** The URL to fetch instead of [url], or null when it cannot be reached from a browser. */
    fun route(url: String): String? {
        val (host, rest) = split(url) ?: return null
        if (host in corsCapableHosts) return url
        val base = relay ?: return null
        if (host !in RELAY_HOSTS) return null
        return "$base/$host$rest"
    }

    /** True when [routed] (a result of [route]) goes through the relay rather than direct. */
    fun isRelayed(routed: String): Boolean = relay != null && routed.startsWith("$relay/")

    companion object {
        /** Hosts that answered a CORS preflight for POST + Authorization from an arbitrary origin. */
        val DEFAULT_CORS_CAPABLE: Set<String> = setOf(
            "api.openai.com",
            "api.groq.com",
            "api.llm7.io",
            "oai.endpoints.kepler.ai.cloud.ovh.net",
        )

        /** Header carrying the optional relay access token (RELAY_TOKEN on the Worker). */
        const val TOKEN_HEADER = "X-IDEaz-Relay"

        /** Must match relay/src/hosts.ts; relay/test/hosts-sync.test.ts fails when they differ. */
        val RELAY_HOSTS: Set<String> = setOf(
            "api.openai.com",
            "api.anthropic.com",
            "generativelanguage.googleapis.com",
            "api.groq.com",
            "api.cerebras.ai",
            "api.mistral.ai",
            "api.deepseek.com",
            "router.huggingface.co",
            "api.kilo.ai",
            "api.llm7.io",
            "oai.endpoints.kepler.ai.cloud.ovh.net",
            "github.com",
        )

        /** `https://host/path?q` -> ("host", "/path?q"). Only https is accepted. */
        internal fun split(url: String): Pair<String, String>? {
            if (!url.startsWith("https://")) return null
            val afterScheme = url.removePrefix("https://")
            val cut = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
            val host = (if (cut < 0) afterScheme else afterScheme.substring(0, cut)).lowercase()
            if (host.isEmpty() || ':' in host || '@' in host) return null
            val rest = if (cut < 0) "/" else afterScheme.substring(cut).let { if (it.startsWith("/")) it else "/$it" }
            return host to rest
        }
    }
}
