package com.hereliesaz.ideaz.azphalt

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SandboxGitHubTest {
    private lateinit var api: MockWebServer
    private lateinit var storage: MockWebServer

    private val bearer = "Bearer ghp_test"

    @Before
    fun start() {
        api = MockWebServer().also { it.start() }
        storage = MockWebServer().also { it.start() }
    }

    @After
    fun stop() {
        api.shutdown()
        storage.shutdown()
    }

    private fun client() = OkHttpSandboxGitHub(
        token = "ghp_test",
        apiBase = api.url("/").toString().trimEnd('/'),
        allowPlainHttp = true,
    )

    @Test
    fun aTokenIsRequiredAndTheApiMustBeHttps() {
        assertThrows(IllegalArgumentException::class.java) { OkHttpSandboxGitHub(" ") }
        assertThrows(IllegalArgumentException::class.java) { OkHttpSandboxGitHub("t", apiBase = "http://api.example.com") }
    }

    @Test
    fun pathSegmentsAreEncodedLikeEncodeURIComponent() {
        assertEquals("feature%2Fx%20y", OkHttpSandboxGitHub.seg("feature/x y"))
        assertEquals("azphalt-llm-com.example.yml", OkHttpSandboxGitHub.seg("azphalt-llm-com.example.yml"))
    }

    @Test
    fun aMissingRepositoryIsNullButOtherErrorsThrow() {
        api.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
        assertNull(runBlocking { client().repo("alice", "nope") })
        api.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
        val e = assertThrows(SandboxGitHubException::class.java) { runBlocking { client().repo("alice", "x") } }
        assertEquals(403, e.status)
    }

    @Test
    fun repoInfoReadsPrivacyAndTheDefaultBranch() {
        api.enqueue(MockResponse().setBody("""{"private":true,"default_branch":"trunk","extra":1}"""))
        assertEquals(SandboxRepoInfo(true, "trunk"), runBlocking { client().repo("alice", "sb") })
        val request = api.takeRequest()
        assertEquals("/repos/alice/sb", request.path)
        assertEquals(bearer, request.getHeader("Authorization"))
    }

    @Test
    fun dispatchSendsTheRefAndASingleTaskInput() {
        api.enqueue(MockResponse().setResponseCode(204))
        runBlocking { client().dispatch("alice", "sb", "azphalt-llm-a.b.yml", "main", """{"correlationId":"x"}""") }
        val request = api.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/repos/alice/sb/actions/workflows/azphalt-llm-a.b.yml/dispatches", request.path)
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("main", (body["ref"] as JsonPrimitive).content)
        val inputs = body["inputs"]!!.jsonObject
        assertEquals(setOf("task"), inputs.keys)
        assertEquals("""{"correlationId":"x"}""", (inputs["task"] as JsonPrimitive).content)
    }

    @Test
    fun runsChecksAndArtifactsAreParsedLeniently() {
        api.enqueue(
            MockResponse().setBody(
                """{"workflow_runs":[{"id":7,"display_title":"azphalt-llm-1","head_sha":"abc","status":"completed","conclusion":"success"},{"no":"id"},3]}""",
            ),
        )
        api.enqueue(MockResponse().setBody("""{"check_runs":[{"output":{"text":"1\tgo"}}]}"""))
        api.enqueue(MockResponse().setBody("""{"check_runs":[]}"""))
        api.enqueue(MockResponse().setBody("""{"artifacts":[{"id":9,"name":"azphalt-llm-result","size_in_bytes":12,"expired":false},{"name":"x"}]}"""))
        val c = client()
        runBlocking {
            assertEquals(
                listOf(SandboxWorkflowRun(7, "azphalt-llm-1", "abc", "completed", "success")),
                c.dispatchRuns("alice", "sb", "w.yml"),
            )
            assertEquals("1\tgo", c.checkRunText("alice", "sb", "abc", "azphalt-llm-1"))
            assertNull(c.checkRunText("alice", "sb", "abc", "azphalt-llm-1"))
            assertEquals(listOf(SandboxArtifact(9, "azphalt-llm-result", 12, false)), c.artifacts("alice", "sb", 7))
        }
        assertTrue(api.takeRequest().path!!.contains("event=workflow_dispatch"))
    }

    @Test
    fun theArtifactRedirectGetsNoAuthorizationHeader() {
        api.enqueue(MockResponse().setResponseCode(302).setHeader("Location", storage.url("/signed/zip").toString()))
        storage.enqueue(MockResponse().setBody("ZIPBYTES"))
        val bytes = runBlocking { client().downloadArtifact("alice", "sb", 9, maxBytes = 1024) }
        assertEquals("ZIPBYTES", bytes.decodeToString())
        assertEquals(bearer, api.takeRequest().getHeader("Authorization"))
        val hop = storage.takeRequest()
        assertEquals("/signed/zip", hop.path)
        assertNull(hop.getHeader("Authorization"))
    }

    @Test
    fun anOversizedDownloadIsRefused() {
        api.enqueue(MockResponse().setResponseCode(302).setHeader("Location", storage.url("/z").toString()))
        storage.enqueue(MockResponse().setBody("x".repeat(100)))
        val e = assertThrows(IllegalStateException::class.java) {
            runBlocking { client().downloadArtifact("alice", "sb", 9, maxBytes = 10) }
        }
        assertTrue(e.message!!.contains("limit"))
    }

    @Test
    fun aRedirectLoopIsStopped() {
        repeat(6) { api.enqueue(MockResponse().setResponseCode(302).setHeader("Location", api.url("/again").toString())) }
        val e = assertThrows(IllegalStateException::class.java) {
            runBlocking { client().downloadArtifact("alice", "sb", 9, maxBytes = 10) }
        }
        assertTrue(e.message!!.contains("redirects"))
    }

    @Test
    fun aFailedDownloadReportsItsStatus() {
        api.enqueue(MockResponse().setResponseCode(410))
        val e = assertThrows(SandboxGitHubException::class.java) {
            runBlocking { client().downloadArtifact("alice", "sb", 9, maxBytes = 10) }
        }
        assertEquals(410, e.status)
    }

    @Test
    fun commitFilesMakesOneCommitAndMovesTheRef() {
        api.enqueue(MockResponse().setBody("""{"object":{"sha":"p1"}}"""))
        api.enqueue(MockResponse().setBody("""{"tree":{"sha":"t0"}}"""))
        api.enqueue(MockResponse().setBody("""{"sha":"b1"}"""))
        api.enqueue(MockResponse().setBody("""{"sha":"t1"}"""))
        api.enqueue(MockResponse().setBody("""{"sha":"c1"}"""))
        api.enqueue(MockResponse().setBody("""{}"""))
        runBlocking { client().commitFiles("alice", "sb", "main", mapOf("a/setup.sh" to "#!".toByteArray()), "msg") }
        val calls = (1..6).map { api.takeRequest() }.map { it.method + " " + it.path }
        assertEquals(
            listOf(
                "GET /repos/alice/sb/git/ref/heads/main",
                "GET /repos/alice/sb/git/commits/p1",
                "POST /repos/alice/sb/git/blobs",
                "POST /repos/alice/sb/git/trees",
                "POST /repos/alice/sb/git/commits",
                "PATCH /repos/alice/sb/git/refs/heads/main",
            ),
            calls,
        )
    }
}
