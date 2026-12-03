package com.hereliesaz.ideaz.azphalt

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/**
 * The wire half of the `github-actions-runner` protocol (azphalt spec/llm.md, "Protocols"),
 * ported from the reference host's `run.ts`. Pure, so it is unit-tested without a network.
 * Everything the runner returns is untrusted model output.
 */

/** Where an installed sandbox package lives; persisted with the installed model. */
@Serializable
data class LlmInstall(
    val owner: String,
    val repo: String,
    val branch: String,
    val packageId: String,
    val version: String,
    /** The runner workflow's file name under `.github/workflows/`. */
    val workflowFile: String,
)

/** The dispatch `task` input. */
data class LlmTask(
    /** Names the run (its `run-name`) and its check run, so a host can find both after a restart. */
    val correlationId: String,
    /** `generate` (the runner's default, so omitted) or `setup`, the post-install smoke test. */
    val op: String? = null,
    val messages: List<LlmTurnMessage>? = null,
    /** Both set only when some segment is tagged (spec: omit both when nothing is tagged). */
    val sessionKey: String? = null,
    val turn: Int? = null,
    /** Endpoint tier only; a sandbox-weights runner ignores it. */
    val model: String? = null,
    val maxTokens: Int? = null,
    val temperature: Double? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("correlationId", correlationId)
        op?.let { put("op", it) }
        messages?.let { list ->
            put(
                "messages",
                buildJsonArray {
                    list.forEach { m ->
                        add(buildJsonObject { put("role", m.role); put("content", m.content) })
                    }
                },
            )
        }
        sessionKey?.let { put("sessionKey", it) }
        turn?.let { put("turn", it) }
        model?.let { put("model", it) }
        maxTokens?.let { put("maxTokens", it) }
        temperature?.let { put("temperature", it) }
    }

    /** The string the workflow receives as its single `task` input. */
    fun toInputString(): String = toJson().toString()
}

/** `result.json`, validated. [status] is `completed` or `failed`; every field is untrusted. */
data class LlmResult(
    val status: String,
    val message: String,
    val text: String? = null,
    val patch: String? = null,
    val branch: String? = null,
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
) {
    val completed: Boolean get() = status == "completed"
}

/** One progress line of a check run. */
data class LlmProgress(val seq: Long, val message: String)

object SandboxProtocol {
    /** Reference bounds from the spec's `github-actions-runner` section. */
    const val MAX_ARTIFACT_BYTES: Long = 4L * 1024 * 1024
    const val MAX_RESULT_BYTES: Long = 2L * 1024 * 1024
    const val RESULT_ARTIFACT_NAME: String = "azphalt-llm-result"

    // GitHub rejects a dispatch whose inputs exceed 65,535 characters; failing here is clearer than
    // five retries of a 422 that can never succeed.
    const val MAX_TASK_INPUT_CHARS: Int = 60_000

    // The result zip is bounded at 4 MB compressed, but skipping an unwanted entry inflates it.
    private const val MAX_SKIPPED_INFLATED_BYTES: Long = 64L * 1024 * 1024
    private const val MAX_ZIP_ENTRIES: Int = 16

    private val json = Json

    private val PROGRESS_LINE = Regex("""(\d+)\t(.*)""")

    /** A correlation id for a new run: `azphalt-llm-` and 16 hex digits. */
    fun newCorrelationId(random: java.security.SecureRandom = java.security.SecureRandom()): String =
        "azphalt-llm-" + ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    /** Every `<seq>\t<message>` line of a check run's `output.text`, in order. Other lines are ignored. */
    fun parseProgress(text: String?): List<LlmProgress> =
        text.orEmpty().split("\n").mapNotNull { line ->
            val m = PROGRESS_LINE.matchEntire(line) ?: return@mapNotNull null
            val seq = m.groupValues[1].toLongOrNull() ?: return@mapNotNull null
            LlmProgress(seq, m.groupValues[2])
        }

    /**
     * The lines of [text] not yet reported: the log is append-only, so a line is new only when its
     * `seq` is above every seq seen so far, which also de-duplicates repeats within one read.
     */
    fun freshProgress(text: String?, lastSeq: Long): List<LlmProgress> {
        var last = lastSeq
        val fresh = mutableListOf<LlmProgress>()
        for (line in parseProgress(text)) {
            if (line.seq > last) {
                last = line.seq
                fresh.add(line)
            }
        }
        return fresh
    }

    private fun failed(message: String) = LlmResult(status = "failed", message = message)

    /** Validate an untrusted `result.json`. Unknown fields are dropped; wrong types fail the result. */
    fun parseResult(raw: ByteArray): LlmResult {
        if (raw.size > MAX_RESULT_BYTES) return failed("result.json exceeds 2 MB")
        val value: JsonElement = try {
            json.parseToJsonElement(raw.decodeToString())
        } catch (e: Exception) {
            return failed("result.json is not JSON")
        }
        val r = value as? JsonObject ?: return failed("result.json is malformed")
        val status = stringOf(r["status"])
        val message = stringOf(r["message"])
        if ((status != "completed" && status != "failed") || message == null) return failed("result.json is malformed")

        val strings = mutableMapOf<String, String>()
        for (k in listOf("text", "patch", "branch")) {
            val v = r[k] ?: continue
            strings[k] = stringOf(v) ?: return failed("result.json $k is not a string")
        }
        val numbers = mutableMapOf<String, Long>()
        for (k in listOf("inputTokens", "outputTokens")) {
            val v = r[k] ?: continue
            numbers[k] = integerOf(v) ?: return failed("result.json $k is not an integer")
        }
        return LlmResult(
            status = status!!,
            message = message,
            text = strings["text"],
            patch = strings["patch"],
            branch = strings["branch"],
            inputTokens = numbers["inputTokens"],
            outputTokens = numbers["outputTokens"],
        )
    }

    /** A JSON string value, else null (numbers, booleans, null, arrays and objects are not strings). */
    private fun stringOf(v: JsonElement?): String? =
        (v as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

    /** A JSON number with an integer value (JavaScript's `Number.isInteger`: `5` and `5.0` both count). */
    private fun integerOf(v: JsonElement): Long? {
        val p = v as? JsonPrimitive ?: return null
        if (p is JsonNull || p.isString) return null
        p.content.toLongOrNull()?.let { return it }
        val d = p.content.toDoubleOrNull() ?: return null
        return if (d.isFinite() && d == Math.floor(d) && Math.abs(d) < 9.0e15) d.toLong() else null
    }

    /**
     * `result.json` from the `azphalt-llm-result` artifact's zip. Only that one entry is ever read,
     * and only up to [MAX_RESULT_BYTES]; the other entries are skipped under a total budget so a
     * small archive cannot be inflated into a time sink. Returns null when there is no usable one.
     */
    fun readResultJson(zip: ByteArray): ByteArray? {
        var result: ByteArray? = null
        var skipped = 0L
        var entries = 0
        ZipInputStream(ByteArrayInputStream(zip)).use { stream ->
            val buffer = ByteArray(8192)
            while (true) {
                val entry = stream.nextEntry ?: break
                entries += 1
                if (entries > MAX_ZIP_ENTRIES) throw IllegalArgumentException("too many entries")
                val wanted = entry.name == "result.json" && result == null
                val out = if (wanted) ByteArrayOutputStream() else null
                var size = 0L
                while (true) {
                    val n = stream.read(buffer)
                    if (n == -1) break
                    size += n
                    if (wanted) {
                        // Stop here rather than skip the rest of the entry, which would inflate it.
                        if (size > MAX_RESULT_BYTES) return null
                        out!!.write(buffer, 0, n)
                    } else {
                        skipped += n
                        if (skipped > MAX_SKIPPED_INFLATED_BYTES) throw IllegalArgumentException("inflates too far")
                    }
                }
                if (wanted) result = out!!.toByteArray()
            }
        }
        return result
    }

    /** Parse the downloaded artifact zip into a result, with the reference's failure messages. */
    fun resultFromZip(zip: ByteArray): LlmResult {
        if (zip.size > MAX_ARTIFACT_BYTES) return failed("result artifact exceeds 4 MB")
        val raw = try {
            readResultJson(zip)
        } catch (e: Exception) {
            return failed("result artifact is not a readable zip")
        }
        return if (raw == null) failed("result artifact holds no result.json (or one over 2 MB)") else parseResult(raw)
    }

    /** Output check (spec: "Output check"): a result whose text or patch carries any session tag is rejected. */
    fun rejectTagged(result: LlmResult, tags: List<String>): LlmResult =
        if (tags.isNotEmpty() &&
            listOfNotNull(result.text, result.patch).any { LlmDelimiters.containsSessionTag(it, tags) }
        ) {
            failed("output contained a session tag; rejected")
        } else {
            result
        }
}
