package com.hereliesaz.ideaz.azphalt

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** A message in the `{ role, content }` shape the sandbox runner takes: `system`, `user` or `assistant`. */
data class LlmTurnMessage(val role: String, val content: String)

/**
 * Rolling delimiters (azphalt spec/llm.md, "Rolling delimiters"), ported from the reference host's
 * `delimiters.ts`. Tag derivation and wrapping are byte-for-byte compatible with it and with the
 * reference runner's `run.py`; [scrub] is the host's fixpoint form, a superset of the runner's
 * single pass.
 *
 * The host wraps each untrusted segment of turn `n` in `⟦tag_n⟧ … ⟦/tag_n⟧`, where
 * `tag_n = base32(HMAC-SHA256(sessionKey, "azphalt-llm-turn:" || n))[0:26]`. Material cannot forge a
 * tag it cannot compute, so it cannot pose as instructions. Output containing any session tag is
 * rejected ([containsSessionTag]).
 */
object LlmDelimiters {
    private const val B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    // Chat-template control tokens and role markers of the common open-weight families (as run.py).
    private val NATIVE_MARKERS =
        Regex("""<\|[A-Za-z0-9_]{1,40}\|>|\[/?INST\]|<</?SYS>>|</?s>|<start_of_turn>|<end_of_turn>""")

    /** RFC 4648 base32, uppercase, unpadded. */
    internal fun base32(bytes: ByteArray): String {
        val out = StringBuilder()
        var bits = 0
        var value = 0
        for (byte in bytes) {
            value = (value shl 8) or (byte.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                out.append(B32[(value ushr (bits - 5)) and 31])
                bits -= 5
            }
            // Keep only the bits not yet emitted so the accumulator never overflows.
            value = value and ((1 shl bits) - 1)
        }
        if (bits > 0) out.append(B32[(value shl (5 - bits)) and 31])
        return out.toString()
    }

    /** A fresh session key: 32 random bytes, unpadded base64url. One per conversation. */
    fun newSessionKey(random: SecureRandom = SecureRandom()): String {
        val raw = ByteArray(32).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
    }

    private fun decodeSessionKey(sessionKey: String): ByteArray {
        // The reference decodes by mapping the URL alphabet back to the standard one, so do the same.
        val raw = Base64.getDecoder().decode(sessionKey.replace('-', '+').replace('_', '/'))
        require(raw.size >= 16) { "sessionKey must decode to at least 16 bytes" }
        return raw
    }

    /** `tag_n` for [sessionKey] (unpadded base64url, at least 16 bytes). */
    fun turnTag(sessionKey: String, n: Int): String {
        val raw = decodeSessionKey(sessionKey)
        require(n >= 0) { "turn must be a non-negative integer" }
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(raw, "HmacSHA256")) }
        return base32(mac.doFinal("azphalt-llm-turn:$n".toByteArray(Charsets.UTF_8))).take(26)
    }

    /** Every tag of the session up to and including [turn], oldest first. */
    fun sessionTags(sessionKey: String, turn: Int): List<String> = (0..turn).map { turnTag(sessionKey, it) }

    /**
     * Remove every session tag and native control marker from untrusted text.
     *
     * Runs to a fixpoint: a single pass is bypassable by nesting, because removing the inner token
     * can splice the surrounding halves into a live one (`<|im_<|x|>start|>`, `[IN[INST]ST]`). Each
     * pass strictly shortens the text, so the loop terminates.
     */
    fun scrub(text: String, tags: List<String>): String {
        var out = text
        while (true) {
            var next = out
            for (tag in tags) next = next.replace("⟦$tag⟧", "").replace("⟦/$tag⟧", "")
            next = NATIVE_MARKERS.replace(next, "")
            if (next == out) return out
            out = next
        }
    }

    /** Wrap untrusted [material] for the current turn (the last of [tags]), scrubbing it first. */
    fun wrap(material: String, tags: List<String>): String {
        val tag = requireNotNull(tags.lastOrNull()) { "wrap needs the session's tags" }
        return "⟦$tag⟧${scrub(material, tags)}⟦/$tag⟧"
    }

    /** True when [text] carries any tag of the session: model output that does is rejected. */
    fun containsSessionTag(text: String, tags: List<String>): Boolean = tags.any { text.contains(it) }

    // JavaScript's String.trim also strips the byte-order mark, which Kotlin does not call whitespace.
    private fun isBlankLikeJs(text: String): Boolean = text.all { it.isWhitespace() || it == '\uFEFF' }

    /**
     * The translator: tagged segments of the current turn become their own `user` messages,
     * scrubbed; text outside tags keeps its role. Throws on an unterminated segment or a tag that
     * survives.
     */
    fun translate(messages: List<LlmTurnMessage>, tags: List<String>): List<LlmTurnMessage> {
        val out = mutableListOf<LlmTurnMessage>()
        fun add(role: String, content: String) {
            if (!isBlankLikeJs(content)) out.add(LlmTurnMessage(role, content))
        }
        for (m in messages) {
            if (tags.isEmpty()) {
                add(m.role, m.content)
                continue
            }
            val tag = tags.last()
            val opening = "⟦$tag⟧"
            val closing = "⟦/$tag⟧"
            var pos = 0
            var start = m.content.indexOf(opening, pos)
            while (start >= 0) {
                val end = m.content.indexOf(closing, start + opening.length)
                check(end >= 0) { "unterminated tagged segment" }
                add(m.role, m.content.substring(pos, start))
                add("user", scrub(m.content.substring(start + opening.length, end), tags))
                pos = end + closing.length
                start = m.content.indexOf(opening, pos)
            }
            add(m.role, m.content.substring(pos))
        }
        check(out.none { containsSessionTag(it.content, tags) }) { "a session tag survived translation" }
        return out
    }
}
