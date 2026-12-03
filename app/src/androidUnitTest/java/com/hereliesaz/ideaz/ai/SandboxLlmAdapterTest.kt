package com.hereliesaz.ideaz.ai

import com.hereliesaz.ideaz.azphalt.LlmInstall
import com.hereliesaz.ideaz.azphalt.LlmResult
import com.hereliesaz.ideaz.azphalt.LlmTurnMessage
import com.hereliesaz.ideaz.azphalt.SandboxArtifact
import com.hereliesaz.ideaz.azphalt.SandboxGitHub
import com.hereliesaz.ideaz.azphalt.SandboxGitHubException
import com.hereliesaz.ideaz.azphalt.SandboxLlmHost
import com.hereliesaz.ideaz.azphalt.SandboxRepoInfo
import com.hereliesaz.ideaz.azphalt.SandboxWorkflowRun
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SandboxLlmAdapterTest {
    private val install = LlmInstall("alice", "sb", "main", "a.b", "1.0.0", "azphalt-llm-a.b.yml")

    /** One finished run named after whatever task was dispatched; [failPolls] throws before it answers. */
    private class Fake(val resultJson: String, var failPolls: MutableList<Exception> = mutableListOf()) : SandboxGitHub {
        var task: String? = null
        var dispatches = 0

        override suspend fun login() = "alice"
        override suspend fun repo(owner: String, repo: String) = SandboxRepoInfo(true, "main")
        override suspend fun createPrivateRepo(owner: String, name: String, description: String, asUser: Boolean) = SandboxRepoInfo(true, "main")
        override suspend fun commitFiles(owner: String, repo: String, branch: String, files: Map<String, ByteArray>, message: String) = Unit
        override suspend fun putSecret(owner: String, repo: String, name: String, value: String) = Unit

        override suspend fun dispatch(owner: String, repo: String, workflowFile: String, ref: String, taskInput: String) {
            dispatches += 1
            task = taskInput
        }

        override suspend fun dispatchRuns(owner: String, repo: String, workflowFile: String): List<SandboxWorkflowRun> {
            if (failPolls.isNotEmpty()) throw failPolls.removeAt(0)
            val id = (Json.parseToJsonElement(task!!).jsonObject["correlationId"] as JsonPrimitive).content
            return listOf(SandboxWorkflowRun(1, id, "sha", "completed", "success"))
        }

        override suspend fun checkRunText(owner: String, repo: String, headSha: String, checkName: String): String? = null
        override suspend fun artifacts(owner: String, repo: String, runId: Long) = listOf(SandboxArtifact(2, "azphalt-llm-result", 10, false))
        override suspend fun downloadArtifact(owner: String, repo: String, artifactId: Long, maxBytes: Long): ByteArray = zip(resultJson)

        private fun zip(json: String): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("result.json"))
                z.write(json.toByteArray())
                z.closeEntry()
            }
            return out.toByteArray()
        }
    }

    private fun adapter(github: Fake, maxResumes: Int = 3) =
        SandboxLlmAdapter(install, github, SandboxLlmHost(github, pause = {}), maxResumes)

    // --- pure half ---

    @Test
    fun turnsMapRolesAndDropEmptyOnes() {
        val turns = SandboxChat.turns(
            listOf(
                ChatMessage("system", "be brief"),
                ChatMessage("user", "hi"),
                ChatMessage("model", "hello"),
                ChatMessage("user", "   "),
            ),
        )
        assertEquals(
            listOf(LlmTurnMessage("system", "be brief"), LlmTurnMessage("user", "hi"), LlmTurnMessage("assistant", "hello")),
            turns,
        )
    }

    @Test
    fun turnsRefuseAnUnknownRoleOrNothingToSend() {
        assertThrows(IllegalStateException::class.java) { SandboxChat.turns(listOf(ChatMessage("tool", "x"))) }
        assertThrows(IllegalStateException::class.java) { SandboxChat.turns(listOf(ChatMessage("user", " "))) }
    }

    @Test
    fun textOfReturnsTheReplyOrTheFailure() {
        assertEquals("hi", SandboxChat.textOf(LlmResult("completed", "ok", text = "hi")))
        val failed = assertThrows(IllegalStateException::class.java) { SandboxChat.textOf(LlmResult("failed", "boom")) }
        assertTrue(failed.message!!.contains("boom"))
        assertThrows(IllegalStateException::class.java) { SandboxChat.textOf(LlmResult("completed", "ok", text = "  ")) }
        val long = assertThrows(IllegalStateException::class.java) { SandboxChat.textOf(LlmResult("failed", "x".repeat(5_000))) }
        assertTrue(long.message!!.length < 600)
    }

    // --- the adapter ---

    @Test
    fun chatDispatchesOnceAndReturnsTheText() = runBlocking {
        val gh = Fake("""{"status":"completed","message":"ok","text":"the answer"}""")
        assertEquals("the answer", adapter(gh).chat(listOf(ChatMessage("user", "q"))))
        assertEquals(1, gh.dispatches)
        val task = Json.parseToJsonElement(gh.task!!).jsonObject
        // Nothing is tagged, so no session key goes out.
        assertEquals(setOf("correlationId", "messages"), task.keys)
        assertEquals(1, (task["messages"] as JsonArray).size)
    }

    @Test
    fun aDroppedConnectionResumesTheSameRunInsteadOfDispatchingAgain() = runBlocking {
        val gh = Fake(
            """{"status":"completed","message":"ok","text":"t"}""",
            failPolls = mutableListOf(IOException("reset"), SandboxGitHubException(502, "bad gateway")),
        )
        assertEquals("t", adapter(gh).chat(listOf(ChatMessage("user", "q"))))
        assertEquals(1, gh.dispatches)
    }

    @Test
    fun aBadTokenIsNotRetried() {
        val gh = Fake("{}", failPolls = mutableListOf(SandboxGitHubException(401, "nope"), SandboxGitHubException(401, "nope")))
        val e = assertThrows(SandboxGitHubException::class.java) {
            runBlocking { adapter(gh).chat(listOf(ChatMessage("user", "q"))) }
        }
        assertEquals(401, e.status)
        assertEquals(1, gh.failPolls.size)
    }

    @Test
    fun resumesAreBounded() {
        val gh = Fake("{}", failPolls = MutableList(10) { IOException("reset") })
        assertThrows(IOException::class.java) {
            runBlocking { adapter(gh, maxResumes = 2).chat(listOf(ChatMessage("user", "q"))) }
        }
        assertEquals(7, gh.failPolls.size)
    }
}
