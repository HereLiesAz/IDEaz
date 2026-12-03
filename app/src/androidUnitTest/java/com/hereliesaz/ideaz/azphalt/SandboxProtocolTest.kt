package com.hereliesaz.ideaz.azphalt

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SandboxProtocolTest {
    private fun result(json: String) = SandboxProtocol.parseResult(json.toByteArray())

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    // --- the dispatch task ---

    @Test
    fun theSetupTaskCarriesOnlyItsIdAndOp() {
        val task = LlmTask(correlationId = "azphalt-llm-0123456789abcdef", op = "setup")
        assertEquals(
            JsonObject(mapOf("correlationId" to JsonPrimitive("azphalt-llm-0123456789abcdef"), "op" to JsonPrimitive("setup"))),
            task.toJson(),
        )
    }

    @Test
    fun aGenerateTaskOmitsEverythingUnsetAndKeepsMessagesInOrder() {
        val task = LlmTask(
            correlationId = "id-1",
            messages = listOf(LlmTurnMessage("user", "hi"), LlmTurnMessage("assistant", "yo"), LlmTurnMessage("user", "more")),
            maxTokens = 256,
            temperature = 0.5,
        )
        val json = Json.parseToJsonElement(task.toInputString()).jsonObject
        assertEquals(setOf("correlationId", "messages", "maxTokens", "temperature"), json.keys)
        val messages = json["messages"] as JsonArray
        assertEquals(listOf("user", "assistant", "user"), messages.map { it.jsonObject["role"]!!.let { r -> (r as JsonPrimitive).content } })
        assertEquals("more", (messages[2].jsonObject["content"] as JsonPrimitive).content)
        assertEquals("256", (json["maxTokens"] as JsonPrimitive).content)
    }

    @Test
    fun aTaggedTaskCarriesTheSessionKeyAndTurn() {
        val json = LlmTask("id", messages = emptyList(), sessionKey = "k", turn = 3).toJson()
        assertEquals("k", (json["sessionKey"] as JsonPrimitive).content)
        assertEquals("3", (json["turn"] as JsonPrimitive).content)
    }

    @Test
    fun correlationIdsAreRunNamesWithSixteenHexDigits() {
        val id = SandboxProtocol.newCorrelationId()
        assertTrue(Regex("azphalt-llm-[0-9a-f]{16}").matches(id))
        assertFalse(id == SandboxProtocol.newCorrelationId())
    }

    // --- result.json ---

    @Test
    fun aWellFormedResultIsParsed() {
        val r = result(
            """{"status":"completed","message":"ok","text":"hello","patch":"diff","branch":"b","inputTokens":12,"outputTokens":3.0,"extra":1}""",
        )
        assertEquals(LlmResult("completed", "ok", "hello", "diff", "b", 12L, 3L), r)
        assertTrue(r.completed)
        assertEquals(LlmResult("failed", "boom"), result("""{"status":"failed","message":"boom"}"""))
    }

    @Test
    fun malformedResultsFailInsteadOfBeingTrusted() {
        assertEquals("result.json is not JSON", result("{nope").message)
        assertEquals("result.json is malformed", result("[]").message)
        assertEquals("result.json is malformed", result("null").message)
        assertEquals("result.json is malformed", result("""{"status":"done","message":"x"}""").message)
        assertEquals("result.json is malformed", result("""{"status":"completed"}""").message)
        assertEquals("result.json is malformed", result("""{"status":"completed","message":5}""").message)
        assertEquals("result.json text is not a string", result("""{"status":"completed","message":"x","text":5}""").message)
        assertEquals("result.json patch is not a string", result("""{"status":"completed","message":"x","patch":null}""").message)
        assertEquals("result.json inputTokens is not an integer", result("""{"status":"completed","message":"x","inputTokens":1.5}""").message)
        assertEquals("result.json outputTokens is not an integer", result("""{"status":"completed","message":"x","outputTokens":"3"}""").message)
        assertEquals("result.json inputTokens is not an integer", result("""{"status":"completed","message":"x","inputTokens":true}""").message)
        assertEquals("failed", result("""{"status":"completed","message":"x","text":5}""").status)
    }

    @Test
    fun aResultOverTwoMegabytesIsRefusedBeforeParsing() {
        val big = ByteArray(SandboxProtocol.MAX_RESULT_BYTES.toInt() + 1) { ' '.code.toByte() }
        assertEquals(LlmResult("failed", "result.json exceeds 2 MB"), SandboxProtocol.parseResult(big))
    }

    // --- the artifact zip ---

    @Test
    fun resultIsReadFromTheArtifactZipAndOnlyFromResultJson() {
        val json = """{"status":"completed","message":"ok","text":"hi"}""".toByteArray()
        val zip = zipOf("other.txt" to "ignored".toByteArray(), "result.json" to json)
        assertEquals(LlmResult("completed", "ok", "hi"), SandboxProtocol.resultFromZip(zip))
    }

    @Test
    fun anArtifactWithoutResultJsonFails() {
        val zip = zipOf("nested/result.json" to "{}".toByteArray())
        assertEquals("result artifact holds no result.json (or one over 2 MB)", SandboxProtocol.resultFromZip(zip).message)
    }

    @Test
    fun aResultJsonThatInflatesPastTwoMegabytesIsNotRead() {
        // Compresses to a few KB, inflates past the bound.
        val bomb = ByteArray(SandboxProtocol.MAX_RESULT_BYTES.toInt() + 1024) { ' '.code.toByte() }
        val zip = zipOf("result.json" to bomb)
        assertTrue(zip.size < SandboxProtocol.MAX_ARTIFACT_BYTES)
        assertNull(SandboxProtocol.readResultJson(zip))
        assertEquals("result artifact holds no result.json (or one over 2 MB)", SandboxProtocol.resultFromZip(zip).message)
    }

    @Test
    fun anOversizedOrBrokenArtifactFails() {
        val oversized = ByteArray(SandboxProtocol.MAX_ARTIFACT_BYTES.toInt() + 1)
        assertEquals("result artifact exceeds 4 MB", SandboxProtocol.resultFromZip(oversized).message)
        // Not a zip at all: no entries, so no result.json.
        assertEquals(
            "result artifact holds no result.json (or one over 2 MB)",
            SandboxProtocol.resultFromZip("not a zip".toByteArray()).message,
        )
        // A zip cut off mid-entry is a read error, not a result.
        val noise = ByteArray(20_000).also { java.util.Random(1).nextBytes(it) }
        val whole = zipOf("result.json" to noise)
        val cut = whole.copyOf(whole.size / 2)
        assertEquals("result artifact is not a readable zip", SandboxProtocol.resultFromZip(cut).message)
    }

    @Test
    fun tooManyEntriesIsNotAReadableZip() {
        val many = zipOf(*(1..20).map { "f$it" to ByteArray(1) }.toTypedArray())
        assertEquals("result artifact is not a readable zip", SandboxProtocol.resultFromZip(many).message)
    }

    // --- progress ---

    @Test
    fun progressLinesAreParsedAndOthersIgnored() {
        val text = "1\tdownloading weights\nnoise\n2\tstarting llama.cpp\n\n3\t\nx\t4\n"
        assertEquals(
            listOf(LlmProgress(1, "downloading weights"), LlmProgress(2, "starting llama.cpp"), LlmProgress(3, "")),
            SandboxProtocol.parseProgress(text),
        )
        assertEquals(emptyList<LlmProgress>(), SandboxProtocol.parseProgress(null))
    }

    @Test
    fun progressIsDeduplicatedBySeqAcrossReads() {
        val first = "1\ta\n2\tb"
        assertEquals(listOf(LlmProgress(1, "a"), LlmProgress(2, "b")), SandboxProtocol.freshProgress(first, 0))
        // The log is append-only: the next read repeats the old lines and adds one.
        val second = "1\ta\n2\tb\n3\tc"
        assertEquals(listOf(LlmProgress(3, "c")), SandboxProtocol.freshProgress(second, 2))
        // A line below an earlier one in the same read is a repeat, not new.
        assertEquals(listOf(LlmProgress(5, "e")), SandboxProtocol.freshProgress("5\te\n4\td\n5\te", 2))
    }

    // --- output check ---

    @Test
    fun outputCarryingASessionTagIsRejected() {
        val tags = listOf("TAGA", "TAGB")
        val tagged = LlmResult("completed", "ok", text = "leak TAGA here")
        assertEquals("failed", SandboxProtocol.rejectTagged(tagged, tags).status)
        assertEquals("output contained a session tag; rejected", SandboxProtocol.rejectTagged(tagged, tags).message)
        assertEquals("failed", SandboxProtocol.rejectTagged(LlmResult("completed", "ok", patch = "TAGB"), tags).status)
        val clean = LlmResult("completed", "ok", text = "fine")
        assertEquals(clean, SandboxProtocol.rejectTagged(clean, tags))
        // With nothing tagged there is no tag to find.
        assertEquals(tagged, SandboxProtocol.rejectTagged(tagged, emptyList()))
    }
}
