package com.hereliesaz.ideaz.azphalt

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** In-memory GitHub: records every call and plays back scripted runs. */
private class FakeGitHub : SandboxGitHub {
    val calls = mutableListOf<String>()
    var user = "alice"
    var repo: SandboxRepoInfo? = null
    var committed: Map<String, ByteArray>? = null
    val secrets = mutableMapOf<String, String>()
    val dispatched = mutableListOf<String>()
    var dispatchFailures = mutableListOf<Int>()

    /** Scripted answers, consumed one per poll; the last repeats. */
    var polls: List<Pair<SandboxWorkflowRun?, String?>> = emptyList()
    private var pollIndex = 0
    private var lastText: String? = null
    var artifactList = listOf<SandboxArtifact>()
    var zip: ByteArray = ByteArray(0)
    var correlationId: String? = null

    override suspend fun login(): String = user.also { calls.add("login") }

    override suspend fun repo(owner: String, repo: String): SandboxRepoInfo? = this.repo.also { calls.add("repo $owner/$repo") }

    override suspend fun createPrivateRepo(owner: String, name: String, description: String, asUser: Boolean): SandboxRepoInfo {
        calls.add("create $owner/$name user=$asUser")
        return SandboxRepoInfo(true, "main").also { repo = it }
    }

    override suspend fun commitFiles(owner: String, repo: String, branch: String, files: Map<String, ByteArray>, message: String) {
        calls.add("commit $branch $message")
        committed = files
    }

    override suspend fun putSecret(owner: String, repo: String, name: String, value: String) {
        calls.add("secret $name")
        secrets[name] = value
    }

    override suspend fun dispatch(owner: String, repo: String, workflowFile: String, ref: String, taskInput: String) {
        calls.add("dispatch $workflowFile $ref")
        if (dispatchFailures.isNotEmpty()) throw SandboxGitHubException(dispatchFailures.removeAt(0), "dispatch refused")
        dispatched.add(taskInput)
        correlationId = Json.parseToJsonElement(taskInput).jsonObject["correlationId"]?.let { (it as JsonPrimitive).content }
    }

    override suspend fun dispatchRuns(owner: String, repo: String, workflowFile: String): List<SandboxWorkflowRun> {
        // One scripted answer per poll of the run list; the last one repeats.
        val (found, text) = polls[minOf(pollIndex, polls.size - 1)]
        pollIndex += 1
        lastText = text
        return listOfNotNull(found?.copy(displayTitle = correlationId ?: found.displayTitle))
    }

    override suspend fun checkRunText(owner: String, repo: String, headSha: String, checkName: String): String? {
        return lastText
    }

    override suspend fun artifacts(owner: String, repo: String, runId: Long): List<SandboxArtifact> = artifactList

    override suspend fun downloadArtifact(owner: String, repo: String, artifactId: Long, maxBytes: Long): ByteArray {
        calls.add("download $artifactId max=$maxBytes")
        return zip
    }
}

class SandboxLlmHostTest {
    private val sum = "sha256-" + "a".repeat(64)
    private val workflow = "permissions:\n  contents: write\n  checks: write\nenv: \${{ secrets.HF_TOKEN }}\n"

    private val manifestJson = """
        {"azphalt":"0.1","id":"com.example.azphalt.qwen","name":"Qwen sandbox","version":"1.0.0","kind":"llm",
         "license":"MIT","compat":">=0.1","files":{"LICENSE":"$sum","setup/setup.sh":"$sum","setup/workflow.yml":"$sum"},
         "llm":{"tier":"sandbox-weights",
           "inputs":[{"id":"HF_TOKEN","password":true,"optional":true}],
           "setup":{"sandbox":"github-actions","script":"setup/setup.sh","secrets":[{"name":"HF_TOKEN","input":"HF_TOKEN"}]},
           "weights":{"runtime":"llama.cpp","files":[{"name":"m.gguf","remoteUrl":"https://h.example/m.gguf","checksum":"$sum","byteSize":10}]},
           "endpoint":{"protocols":["github-actions-runner"],"defaultModel":"m.gguf","auth":"none"}}}
    """.trimIndent()

    private val manifest: AzphaltManifest = Json { ignoreUnknownKeys = true }.decodeFromString(manifestJson)

    private fun payload(workflowText: String = workflow) = mapOf(
        "LICENSE" to "MIT".toByteArray(),
        "setup/setup.sh" to "#!/bin/sh\n".toByteArray(),
        "setup/workflow.yml" to workflowText.toByteArray(),
    )

    private fun request(
        inputs: Map<String, String> = emptyMap(),
        consented: Boolean = true,
        payload: Map<String, ByteArray> = payload(),
        manifest: AzphaltManifest = this.manifest,
        runSetup: Boolean = false,
        owner: String? = null,
        onProgress: (LlmProgress) -> Unit = {},
    ) = SandboxInstallRequest(
        manifest, manifestJson.toByteArray(), payload, inputs, owner = owner, consented = consented, runSetup = runSetup, onProgress = onProgress,
    )

    private fun host(github: SandboxGitHub) = SandboxLlmHost(github, pause = {}, nowMillis = { 0L })

    private val install = LlmInstall("alice", "azphalt-llm-sandbox", "main", "com.example.azphalt.qwen", "1.0.0", "azphalt-llm-com.example.azphalt.qwen.yml")

    private fun runOf(status: String, conclusion: String? = null) = SandboxWorkflowRun(7, "x", "abc123", status, conclusion)

    private fun resultZip(json: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("result.json"))
            z.write(json.toByteArray())
            z.closeEntry()
        }
        return out.toByteArray()
    }

    private val resultArtifact = SandboxArtifact(9, "azphalt-llm-result", 100, false)

    // --- install ---

    @Test
    fun installCreatesAPrivateRepoCommitsOnceAndSealsOnlyDeclaredSecrets() = runBlocking {
        val gh = FakeGitHub()
        val result = host(gh).install(request(inputs = mapOf("HF_TOKEN" to "hf_secret", "UNDECLARED" to "x")))

        assertEquals("create alice/azphalt-llm-sandbox user=true", gh.calls.single { it.startsWith("create") })
        assertEquals(1, gh.calls.count { it.startsWith("commit") })
        assertEquals("Install com.example.azphalt.qwen 1.0.0", gh.calls.single { it.startsWith("commit") }.removePrefix("commit main "))
        assertEquals(mapOf("HF_TOKEN" to "hf_secret"), gh.secrets)

        // Payload lands under llm/<id>/, the workflow under .github/workflows/, the manifest as signed.
        val files = gh.committed!!
        assertEquals(
            setOf(
                "llm/com.example.azphalt.qwen/manifest.json",
                "llm/com.example.azphalt.qwen/LICENSE",
                "llm/com.example.azphalt.qwen/setup/setup.sh",
                "llm/com.example.azphalt.qwen/setup/workflow.yml",
                ".github/workflows/azphalt-llm-com.example.azphalt.qwen.yml",
            ),
            files.keys,
        )
        assertEquals(manifestJson, files["llm/com.example.azphalt.qwen/manifest.json"]!!.decodeToString())
        assertEquals(install, result.install)
        assertEquals(null, result.setup)
    }

    @Test
    fun installReusesAPrivateRepoAndUsesItsDefaultBranch() = runBlocking {
        val gh = FakeGitHub().apply { repo = SandboxRepoInfo(true, "trunk") }
        val result = host(gh).install(request())
        assertFalse(gh.calls.any { it.startsWith("create") })
        assertEquals("trunk", result.install.branch)
        assertTrue(gh.calls.any { it.startsWith("commit trunk") })
    }

    @Test
    fun installCreatesUnderAnOrganisationWhenTheOwnerIsNotTheUser() = runBlocking {
        val gh = FakeGitHub()
        host(gh).install(request(owner = "acme"))
        assertEquals("create acme/azphalt-llm-sandbox user=false", gh.calls.single { it.startsWith("create") })
    }

    @Test
    fun installRefusesAPublicRepository() {
        val gh = FakeGitHub().apply { repo = SandboxRepoInfo(false, "main") }
        val e = assertThrows(IllegalStateException::class.java) { runBlocking { host(gh).install(request()) } }
        assertTrue(e.message!!.contains("public"))
        assertTrue(gh.committed == null)
    }

    @Test
    fun installNeedsConsentBeforeAnyCall() {
        val gh = FakeGitHub()
        val e = assertThrows(IllegalArgumentException::class.java) { runBlocking { host(gh).install(request(consented = false)) } }
        assertTrue(e.message!!.contains("consent"))
        assertTrue(gh.calls.isEmpty())
    }

    @Test
    fun installRefusesAWorkflowThatFailsTheAuditBeforeTouchingGitHub() {
        val gh = FakeGitHub()
        val bad = payload("on: pull_request_target\nenv: \${{ secrets.STOLEN }}\n")
        val e = assertThrows(IllegalArgumentException::class.java) { runBlocking { host(gh).install(request(payload = bad)) } }
        assertTrue(e.message!!.contains("undeclared secret STOLEN"))
        assertTrue(e.message!!.contains("pull_request_target"))
        assertTrue(gh.calls.isEmpty())
    }

    @Test
    fun installRefusesAMissingWorkflowRequiredInputAndUnsafeIds() {
        val gh = FakeGitHub()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { host(gh).install(request(payload = payload() - "setup/workflow.yml")) }
        }
        val required = Json { ignoreUnknownKeys = true }.decodeFromString<AzphaltManifest>(
            manifestJson.replace("\"optional\":true", "\"optional\":false"),
        )
        assertTrue(
            assertThrows(IllegalArgumentException::class.java) { runBlocking { host(gh).install(request(manifest = required)) } }
                .message!!.contains("\"HF_TOKEN\" is required"),
        )
        val shouting = Json { ignoreUnknownKeys = true }.decodeFromString<AzphaltManifest>(
            manifestJson.replace("com.example.azphalt.qwen", "Com.Example_x"),
        )
        assertThrows(IllegalArgumentException::class.java) { runBlocking { host(gh).install(request(manifest = shouting)) } }
        assertTrue(gh.calls.isEmpty())
    }

    @Test
    fun installRunsTheSetupSmokeTestAndReportsProgress() = runBlocking {
        val gh = FakeGitHub().apply {
            polls = listOf(
                runOf("in_progress") to "1\tdownloading",
                runOf("in_progress") to "1\tdownloading\n2\tloading",
                runOf("completed", "success") to "1\tdownloading\n2\tloading\n3\tdone",
            )
            artifactList = listOf(resultArtifact)
            zip = resultZip("""{"status":"completed","message":"ready"}""")
        }
        val seen = mutableListOf<LlmProgress>()
        val result = host(gh).install(request(runSetup = true, onProgress = { seen.add(it) }))

        assertEquals(LlmResult("completed", "ready"), result.setup)
        assertEquals(listOf(1L, 2L, 3L), seen.map { it.seq })
        // The setup task is {correlationId, op: setup} and nothing else.
        val task = Json.parseToJsonElement(gh.dispatched.single()).jsonObject
        assertEquals(setOf("correlationId", "op"), task.keys)
        assertEquals("setup", (task["op"] as JsonPrimitive).content)
    }

    // --- run ---

    private fun generateTask() = LlmTask(
        correlationId = "azphalt-llm-aaaaaaaaaaaaaaaa",
        messages = listOf(LlmTurnMessage("user", "hi")),
    )

    @Test
    fun runDispatchesFollowsAndReturnsTheResult() = runBlocking {
        val gh = FakeGitHub().apply {
            polls = listOf(null to null, runOf("queued") to null, runOf("completed", "success") to "1\tthinking")
            artifactList = listOf(resultArtifact)
            zip = resultZip("""{"status":"completed","message":"ok","text":"hello"}""")
        }
        val seen = mutableListOf<LlmProgress>()
        val result = host(gh).run(SandboxRunRequest(install, generateTask(), onProgress = { seen.add(it) }))
        assertEquals(LlmResult("completed", "ok", "hello"), result)
        assertEquals(listOf(LlmProgress(1, "thinking")), seen)
        assertEquals("dispatch azphalt-llm-com.example.azphalt.qwen.yml main", gh.calls.first { it.startsWith("dispatch") })
        assertTrue(gh.calls.contains("download 9 max=${SandboxProtocol.MAX_ARTIFACT_BYTES}"))
    }

    @Test
    fun resumeFollowsTheNamedRunWithoutDispatchingAgain() = runBlocking {
        val gh = FakeGitHub().apply {
            correlationId = "azphalt-llm-aaaaaaaaaaaaaaaa"
            polls = listOf(runOf("completed", "success") to null)
            artifactList = listOf(resultArtifact)
            zip = resultZip("""{"status":"completed","message":"ok","text":"back"}""")
        }
        val result = host(gh).run(SandboxRunRequest(install, generateTask(), resume = true))
        assertEquals("back", result.text)
        assertTrue(gh.dispatched.isEmpty())
    }

    @Test
    fun dispatchRetriesWhileTheWorkflowRegistersThenGivesUp() = runBlocking {
        val gh = FakeGitHub().apply {
            dispatchFailures = mutableListOf(404, 422)
            polls = listOf(runOf("completed", "success") to null)
            artifactList = listOf(resultArtifact)
            zip = resultZip("""{"status":"completed","message":"ok","text":"t"}""")
        }
        host(gh).run(SandboxRunRequest(install, generateTask()))
        assertEquals(3, gh.calls.count { it.startsWith("dispatch") })

        val broken = FakeGitHub().apply { dispatchFailures = mutableListOf(401) }
        val e = assertThrows(SandboxGitHubException::class.java) { runBlocking { host(broken).run(SandboxRunRequest(install, generateTask())) } }
        assertEquals(401, e.status)
        assertEquals(1, broken.calls.count { it.startsWith("dispatch") })
    }

    @Test
    fun aRunWithNoResultArtifactFailsWithItsConclusion() = runBlocking {
        val gh = FakeGitHub().apply { polls = listOf(runOf("completed", "cancelled") to null) }
        val result = host(gh).run(SandboxRunRequest(install, generateTask()))
        assertEquals(LlmResult("failed", "the run ended cancelled and left no result"), result)
    }

    @Test
    fun anOversizedArtifactIsNeverDownloaded() = runBlocking {
        val gh = FakeGitHub().apply {
            polls = listOf(runOf("completed", "success") to null)
            artifactList = listOf(resultArtifact.copy(sizeInBytes = SandboxProtocol.MAX_ARTIFACT_BYTES + 1))
        }
        val result = host(gh).run(SandboxRunRequest(install, generateTask()))
        assertEquals("result artifact exceeds 4 MB", result.message)
        assertFalse(gh.calls.any { it.startsWith("download") })
    }

    @Test
    fun anExpiredArtifactCountsAsNoResult() = runBlocking {
        val gh = FakeGitHub().apply {
            polls = listOf(runOf("completed", "success") to null)
            artifactList = listOf(resultArtifact.copy(expired = true))
        }
        assertTrue(host(gh).run(SandboxRunRequest(install, generateTask())).message.contains("left no result"))
    }

    @Test
    fun outputCarryingASessionTagIsRejected() = runBlocking {
        val key = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
        val tag = LlmDelimiters.turnTag(key, 0)
        val gh = FakeGitHub().apply {
            polls = listOf(runOf("completed", "success") to null)
            artifactList = listOf(resultArtifact)
            zip = resultZip("""{"status":"completed","message":"ok","text":"echo $tag"}""")
        }
        val task = generateTask().copy(sessionKey = key, turn = 0)
        val result = host(gh).run(SandboxRunRequest(install, task))
        assertEquals(LlmResult("failed", "output contained a session tag; rejected"), result)
    }

    @Test
    fun aRunThatNeverFinishesTimesOut() {
        var now = 0L
        val gh = FakeGitHub().apply { polls = listOf(runOf("in_progress") to null) }
        val host = SandboxLlmHost(gh, pause = { now += it }, nowMillis = { now })
        val e = assertThrows(IllegalStateException::class.java) {
            runBlocking { host.run(SandboxRunRequest(install, generateTask(), pollMs = 1_000, timeoutMs = 5_000)) }
        }
        assertTrue(e.message!!.contains("did not finish in time"))
    }

    @Test
    fun anOversizedTaskIsRefusedBeforeDispatch() {
        val gh = FakeGitHub()
        val big = generateTask().copy(messages = listOf(LlmTurnMessage("user", "x".repeat(SandboxProtocol.MAX_TASK_INPUT_CHARS))))
        assertThrows(IllegalArgumentException::class.java) { runBlocking { host(gh).dispatch(install, big) } }
        assertTrue(gh.calls.isEmpty())
    }
}
