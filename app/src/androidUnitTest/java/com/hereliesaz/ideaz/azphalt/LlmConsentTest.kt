package com.hereliesaz.ideaz.azphalt

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmConsentTest {
    private val sum = "sha256-" + "a".repeat(64)

    /** A sandbox-weights manifest as the spec's example shows it, with a keyed optional input. */
    private fun manifest(extraLlm: String = "", kind: String = "llm"): AzphaltManifest = Json { ignoreUnknownKeys = true }.decodeFromString(
        """
        {"azphalt":"0.1","id":"com.example.azphalt.qwen","name":"Qwen sandbox","version":"1.0.0","kind":"$kind",
         "license":"MIT","compat":">=0.1","files":{"LICENSE":"$sum","setup/setup.sh":"$sum"},
         "llm":{
           "tier":"sandbox-weights",
           "inputs":[{"id":"HF_TOKEN","password":true,"optional":true,"description":"Hugging Face token"}],
           "setup":{"sandbox":"github-actions","script":"setup/setup.sh",
             "requires":{"githubToken":["contents:write","actions:write"]},
             "secrets":[{"name":"HF_TOKEN","input":"HF_TOKEN"}],
             "fetches":[{"url":"https://github.com/ggml-org/llama.cpp/releases/download/b1/llama.zip","checksum":"$sum"}]},
           "weights":{"runtime":"llama.cpp",
             "files":[{"name":"model.gguf","remoteUrl":"https://huggingface.co/q/model.gguf","checksum":"$sum","byteSize":1120000000},
                      {"name":"tok.json","remoteUrl":"https://huggingface.co/q/tok.json","checksum":"$sum","byteSize":5000}],
             "modelLicense":{"spdx":"Apache-2.0","commercialUse":true,"url":"https://example.com/l"},
             "requirements":{"accelerator":"cpu","minRamMB":3072,"minDiskMB":2048,"minCpuCores":2,"contextTokens":4096}},
           "endpoint":{"protocols":["github-actions-runner"],"defaultModel":"model.gguf","auth":"none"},
           "run":{"permissions":{"contents":"write","checks":"write"}},
           "dataHandling":{"prompts":"not-retained","modelPinned":true,"operator":"GitHub (sandbox runner only)"}
           $extraLlm
         }}
        """.trimIndent(),
    )

    @Test
    fun consentCollectsEverythingThePanelMustShow() {
        val c = llmConsent(manifest())
        assertEquals("sandbox-weights", c.tier)
        assertEquals("sandbox", c.runs)
        assertNull(c.endpointHost)
        assertEquals("model.gguf", c.defaultModel)
        assertEquals("not-retained", c.dataHandling?.prompts)
        assertEquals("Apache-2.0", c.modelLicense?.spdx)
        assertEquals(1_120_005_000L, c.weightsBytes)
        assertEquals(listOf("contents:write", "actions:write"), c.setupTokenPermissions)
        assertEquals(listOf(LlmConsentInput("HF_TOKEN", "Hugging Face token", true, "HF_TOKEN")), c.inputs)
        // Setup downloads come first, then every weights member.
        assertEquals(
            listOf(
                "https://github.com/ggml-org/llama.cpp/releases/download/b1/llama.zip",
                "https://huggingface.co/q/model.gguf",
                "https://huggingface.co/q/tok.json",
            ),
            c.fetches,
        )
        assertEquals(mapOf("contents" to "write", "checks" to "write"), c.runPermissions)
        assertEquals("CPU only, 3072 MB memory, 2048 MB disk, 2 CPU cores, 4096-token context", c.requirements?.summary())
    }

    @Test
    fun consentRefusesAPackageThatIsNotAnLlm() {
        assertThrows(IllegalArgumentException::class.java) { llmConsent(manifest(kind = "app")) }
    }

    @Test
    fun consentShowsAPlaceholderForATemplatedEndpointInsteadOfThrowing() {
        val templated = Json { ignoreUnknownKeys = true }.decodeFromString<AzphaltManifest>(
            """{"azphalt":"0.1","id":"a.b","name":"N","version":"1.0.0","kind":"llm","license":"MIT","compat":">=0.1",
                "llm":{"tier":"endpoint","endpoint":{"protocols":["openai-chat"],"baseUrl":"${'$'}{input:URL}","auth":"none"}}}""",
        )
        assertEquals("(supplied by you: URL)", llmConsent(templated).endpointHost)
    }

    @Test
    fun formatBytesReadsForAHuman() {
        assertEquals("1.1 GB", formatBytes(1_120_005_000L))
        assertEquals("5 MB", formatBytes(5_000_000L))
        assertEquals("900 bytes", formatBytes(900))
        assertEquals("unknown size", formatBytes(0))
    }

    // --- auditWorkflow ---

    @Test
    fun aCleanWorkflowPasses() {
        val workflow = """
            name: runner
            on:
              workflow_dispatch:
                inputs:
                  task: {required: true}
            permissions:
              contents: write
              checks: write
              actions: read
            jobs:
              run:
                steps:
                  - env:
                      HF_TOKEN: ${'$'}{{ secrets.HF_TOKEN }}
                      GH: ${'$'}{{ secrets.GITHUB_TOKEN }}
        """.trimIndent()
        assertEquals(emptyList<String>(), auditWorkflow(workflow, listOf("HF_TOKEN")))
    }

    @Test
    fun auditFlagsUndeclaredSecretsAndEnumeration() {
        assertEquals(
            listOf("references undeclared secret STOLEN"),
            auditWorkflow("env: \${{ secrets.STOLEN }}", listOf("HF_TOKEN")),
        )
        assertTrue(auditWorkflow("x: \${{ toJSON(secrets) }}", emptyList()).contains("enumerates or forwards all secrets"))
        assertTrue(auditWorkflow("x: \${{ secrets['A'] }}", emptyList()).contains("enumerates or forwards all secrets"))
        assertTrue(auditWorkflow("uses: ./.github/workflows/x.yml\nsecrets: inherit", emptyList()).contains("enumerates or forwards all secrets"))
    }

    @Test
    fun auditFlagsDangerousTriggersAndPermissions() {
        assertEquals(listOf("uses the pull_request_target trigger"), auditWorkflow("on: pull_request_target", emptyList()))
        assertEquals(listOf("requests write-all permissions"), auditWorkflow("permissions: write-all", emptyList()))
        val writes = auditWorkflow("permissions:\n  contents: write\n  checks: write\n  actions: write\n  id-token: write\n", emptyList())
        assertEquals(listOf("requests write on \"actions\"", "requests write on \"id-token\""), writes)
        // Read is always fine, and write on the two allowed scopes is the ceiling.
        assertEquals(emptyList<String>(), auditWorkflow("permissions:\n  contents: write\n  checks: write\n  packages: read\n", emptyList()))
    }

    // --- runnerProblem ---

    @Test
    fun runnerRequirementsAreComparedWithTheStandardRunner() {
        assertNull(runnerProblem(null))
        assertNull(runnerProblem(AzphaltLlmRequirements(accelerator = "cpu", minRamMB = 3072, minDiskMB = 2048, minCpuCores = 2)))
        assertTrue(runnerProblem(AzphaltLlmRequirements(accelerator = "gpu"))!!.contains("gpu accelerator"))
        assertTrue(runnerProblem(AzphaltLlmRequirements(accelerator = "nnapi"))!!.contains("nnapi"))
        assertTrue(runnerProblem(AzphaltLlmRequirements(minRamMB = 16_384))!!.contains("memory"))
        assertTrue(runnerProblem(AzphaltLlmRequirements(minDiskMB = 100_000))!!.contains("disk"))
        assertTrue(runnerProblem(AzphaltLlmRequirements(minCpuCores = 8))!!.contains("CPU cores"))
        // A runner with a GPU meets a gpu requirement.
        assertNull(runnerProblem(AzphaltLlmRequirements(accelerator = "gpu"), SandboxRunner(4, 16_384, 50_000, gpu = true)))
    }
}
