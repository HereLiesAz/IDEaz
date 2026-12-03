package com.hereliesaz.ideaz.azphalt

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** prepare and install of a `sandbox-weights` package through the store service, with no network beyond a mock repository. */
class AzphaltSandboxStoreTest {
    private val server = MockWebServer()
    private val store = TestKey()
    private val publisher = TestKey()
    private var packageBytes = ByteArray(0)

    private val goodWorkflow = "permissions:\n  contents: write\n  checks: write\nenv: \${{ secrets.HF_TOKEN }}\n"

    private fun sandboxManifest(files: Map<String, ByteArray>, requirements: String = """"minRamMB":3072"""): ByteArray {
        val listed = files.entries.joinToString(",") { "\"${it.key}\":\"${sha256(it.value)}\"" }
        val sum = "sha256-" + "a".repeat(64)
        return """
            {"azphalt":"0.1","id":"sandbox.llm","name":"Sandbox LLM","version":"1.0.0","kind":"llm",
             "license":"MIT","compat":">=0.1","targetApps":["com.hereliesaz.ideaz"],"files":{$listed},
             "llm":{"tier":"sandbox-weights",
               "inputs":[{"id":"HF_TOKEN","password":true,"optional":true}],
               "setup":{"sandbox":"github-actions","script":"setup/setup.sh","secrets":[{"name":"HF_TOKEN","input":"HF_TOKEN"}]},
               "weights":{"runtime":"llama.cpp",
                 "files":[{"name":"m.gguf","remoteUrl":"https://h.example/m.gguf","checksum":"$sum","byteSize":10}],
                 "requirements":{$requirements}},
               "endpoint":{"protocols":["github-actions-runner"],"defaultModel":"m.gguf","auth":"none"},
               "dataHandling":{"prompts":"not-retained","modelPinned":true,"operator":"GitHub (sandbox runner only)"}}}
        """.trimIndent().toByteArray()
    }

    private fun sandboxPackage(
        workflow: String? = goodWorkflow,
        requirements: String = """"minRamMB":3072""",
        voucher: TestKey? = store,
    ): ByteArray {
        val files = mutableMapOf(
            "LICENSE" to "MIT".toByteArray(),
            "setup/setup.sh" to "#!/bin/sh\n".toByteArray(),
        )
        workflow?.let { files["setup/workflow.yml"] = it.toByteArray() }
        val manifest = sandboxManifest(files, requirements)
        return zip(files + ("manifest.json" to manifest) + ("signature.json" to signatureJson(manifest, publisher, voucher)))
    }

    @Before
    fun setUp() {
        packageBytes = sandboxPackage()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path.orEmpty()) {
                "/.well-known/azphalt-repository.json" -> json(
                    """{"name":"Test","version":"0.1","signingKeys":[{"publicKey":"${store.publicKey}","label":"store"}]}""",
                )
                "/packages/sandbox.llm" -> json(
                    """{"id":"sandbox.llm","name":"Sandbox LLM","version":"1.0.0","latest":"1.0.0","kind":"llm","targetApps":["com.hereliesaz.ideaz"]}""",
                )
                "/packages/sandbox.llm/versions/1.0.0/download" -> MockResponse().setBody(Buffer().write(packageBytes))
                "/revocations" -> json("""{"revocations":[]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun service(kv: MemoryKv = MemoryKv()) = AzphaltLlmStoreService(
        AzphaltRepositoryClient(server.url("/").toString(), OkHttpClient(), 1 shl 20, 1 shl 20, allowPlainHttp = true),
        AzphaltPackageVerifier(KeyValuePublisherPinStore(kv)),
        InstalledLlmStore(kv),
        trustedKeysFor = { listOf(AzphaltSigningKey(store.publicKey)) },
        sandboxHostFor = { SandboxLlmHost(it, pause = {}) },
    )

    /** A GitHub whose smoke run finishes with [result] (a result.json body). */
    private class Github(private val result: String) : SandboxGitHub {
        val commits = mutableListOf<Map<String, ByteArray>>()
        val secrets = mutableMapOf<String, String>()
        private var task: String? = null

        override suspend fun login() = "alice"
        override suspend fun repo(owner: String, repo: String) = SandboxRepoInfo(true, "main")
        override suspend fun createPrivateRepo(owner: String, name: String, description: String, asUser: Boolean) = SandboxRepoInfo(true, "main")
        override suspend fun commitFiles(owner: String, repo: String, branch: String, files: Map<String, ByteArray>, message: String) {
            commits.add(files)
        }
        override suspend fun putSecret(owner: String, repo: String, name: String, value: String) {
            secrets[name] = value
        }
        override suspend fun dispatch(owner: String, repo: String, workflowFile: String, ref: String, taskInput: String) {
            task = taskInput
        }
        override suspend fun dispatchRuns(owner: String, repo: String, workflowFile: String): List<SandboxWorkflowRun> {
            val id = (Json.parseToJsonElement(task!!).jsonObject["correlationId"] as JsonPrimitive).content
            return listOf(SandboxWorkflowRun(1, id, "sha", "completed", "success"))
        }
        override suspend fun checkRunText(owner: String, repo: String, headSha: String, checkName: String): String? = null
        override suspend fun artifacts(owner: String, repo: String, runId: Long) = listOf(SandboxArtifact(2, "azphalt-llm-result", 10, false))
        override suspend fun downloadArtifact(owner: String, repo: String, artifactId: Long, maxBytes: Long): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("result.json"))
                z.write(result.toByteArray())
                z.closeEntry()
            }
            return out.toByteArray()
        }
    }

    private val ok = """{"status":"completed","message":"ready"}"""

    @Test
    fun prepareOffersTheConsentPanelForAVerifiedSandboxPackage() = runBlocking {
        val prepared = service().prepareLlmInstall("sandbox.llm")
        assertTrue(prepared.isSandbox)
        assertTrue(prepared.verification.trusted)
        assertEquals("sandbox-weights", prepared.consent.tier)
        assertEquals(10L, prepared.consent.weightsBytes)
        assertEquals(listOf("HF_TOKEN"), prepared.sandboxInputs.map { it.id })
    }

    @Test
    fun prepareRefusesAPackageThatCouldNeverInstall() {
        assertThrows(IllegalArgumentException::class.java) {
            packageBytes = sandboxPackage(workflow = null)
            runBlocking { service().prepareLlmInstall("sandbox.llm") }
        }.message!!.let { assertTrue(it, it.contains("runner workflow")) }

        packageBytes = sandboxPackage(workflow = "env: \${{ secrets.STOLEN }}\n")
        assertTrue(
            assertThrows(IllegalArgumentException::class.java) { runBlocking { service().prepareLlmInstall("sandbox.llm") } }
                .message!!.contains("undeclared secret STOLEN"),
        )

        packageBytes = sandboxPackage(requirements = """"accelerator":"gpu"""")
        assertTrue(
            assertThrows(IllegalArgumentException::class.java) { runBlocking { service().prepareLlmInstall("sandbox.llm") } }
                .message!!.contains("gpu"),
        )
    }

    @Test
    fun theDirectInstallPathRefusesASandboxPackage() {
        val svc = service()
        val prepared = runBlocking { svc.prepareLlmInstall("sandbox.llm") }
        assertTrue(
            assertThrows(IllegalArgumentException::class.java) { runBlocking { svc.installLlm(prepared, 0) } }
                .message!!.contains("installSandboxLlm"),
        )
    }

    @Test
    fun installNeedsExplicitConfirmationAndRegistersNothingWithoutIt() {
        val kv = MemoryKv()
        val svc = service(kv)
        val prepared = runBlocking { svc.prepareLlmInstall("sandbox.llm") }
        val gh = Github(ok)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { svc.installSandboxLlm(prepared, 1, gh, consented = false) }
        }
        assertTrue(gh.commits.isEmpty())
        assertTrue(InstalledLlmStore(kv).all().isEmpty())
    }

    @Test
    fun installCommitsTheSandboxSealsTheKeyAndRegistersTheModel() = runBlocking {
        val kv = MemoryKv()
        val svc = service(kv)
        val prepared = svc.prepareLlmInstall("sandbox.llm")
        val gh = Github(ok)
        val installed = svc.installSandboxLlm(prepared, 99, gh, consented = true, inputValues = mapOf("HF_TOKEN" to "hf_x"))

        assertEquals(mapOf("HF_TOKEN" to "hf_x"), gh.secrets)
        assertTrue(gh.commits.single().containsKey(".github/workflows/azphalt-llm-sandbox.llm.yml"))
        assertEquals(SANDBOX_RUNNER_PROTOCOL, installed.protocol)
        assertEquals("none", installed.auth)
        assertTrue(installed.isSandbox)
        val sandbox = installed.sandbox
        assertNotNull(sandbox)
        assertEquals(LlmInstall("alice", "azphalt-llm-sandbox", "main", "sandbox.llm", "1.0.0", "azphalt-llm-sandbox.llm.yml"), sandbox)
        assertEquals(listOf(installed), InstalledLlmStore(kv).all())
        // The publisher is pinned after a trusted install, exactly as for a direct package.
        assertEquals(publisher.publicKey, KeyValuePublisherPinStore(kv).keyFor("sandbox.llm"))
    }

    @Test
    fun aFailedSmokeRunDoesNotRegisterTheModel() {
        val kv = MemoryKv()
        val svc = service(kv)
        val prepared = runBlocking { svc.prepareLlmInstall("sandbox.llm") }
        val e = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                svc.installSandboxLlm(prepared, 1, Github("""{"status":"failed","message":"out of disk"}"""), consented = true)
            }
        }
        assertTrue(e.message!!.contains("out of disk"))
        assertTrue(InstalledLlmStore(kv).all().isEmpty())
        assertNull(KeyValuePublisherPinStore(kv).keyFor("sandbox.llm"))
    }

    @Test
    fun anUntrustedSandboxPackageNeedsExplicitApproval() {
        packageBytes = sandboxPackage(voucher = null)
        val svc = service()
        val prepared = runBlocking { svc.prepareLlmInstall("sandbox.llm") }
        assertFalse(prepared.verification.trusted)
        val gh = Github(ok)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { svc.installSandboxLlm(prepared, 1, gh, consented = true) }
        }
        assertTrue(gh.commits.isEmpty())
        runBlocking { svc.installSandboxLlm(prepared, 1, gh, consented = true, allowUntrustedSigner = true) }
        assertEquals(1, gh.commits.size)
    }
}
