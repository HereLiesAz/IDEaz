package com.hereliesaz.ideaz.ai

import com.hereliesaz.ideaz.azphalt.A2A_PROTOCOL
import com.hereliesaz.ideaz.azphalt.AzphaltLlm
import com.hereliesaz.ideaz.azphalt.AzphaltLlmDataHandling
import com.hereliesaz.ideaz.azphalt.AzphaltLlmEndpoint
import com.hereliesaz.ideaz.azphalt.AzphaltLlmInput
import com.hereliesaz.ideaz.azphalt.a2aOriginOf
import com.hereliesaz.ideaz.azphalt.a2aProblem
import com.hereliesaz.ideaz.azphalt.usableProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class A2aProtocolTest {
    private fun obj(text: String) = A2aProtocol.parseObject(text)

    // --- origin rules (spec/llm.md: https, no credentials, port, query or fragment) ---

    @Test
    fun originAcceptsOnlyAPlainHttpsHost() {
        assertEquals("https://agent.example", a2aOriginOf("https://agent.example"))
        assertEquals("https://agent.example", a2aOriginOf("https://AGENT.example/a2a/path"))
        assertNull(a2aOriginOf("http://agent.example"))
        assertNull(a2aOriginOf("https://user:pw@agent.example"))
        assertNull(a2aOriginOf("https://agent.example:8443"))
        assertNull(a2aOriginOf("https://agent.example/x?q=1"))
        assertNull(a2aOriginOf("https://agent.example/x#frag"))
        assertNull(a2aOriginOf("not a url"))
        assertNull(a2aOriginOf(null))
    }

    private fun llm(
        protocols: List<String> = listOf(A2A_PROTOCOL),
        baseUrl: String? = "https://agent.example/a2a",
        card: String? = "https://agent.example/.well-known/agent-card.json",
        tier: String = "endpoint",
        auth: String = "none",
        authInput: String? = null,
        inputs: List<AzphaltLlmInput> = emptyList(),
        handling: AzphaltLlmDataHandling? = AzphaltLlmDataHandling(prompts = "unknown", operator = "Op"),
    ) = AzphaltLlm(tier, inputs, AzphaltLlmEndpoint(protocols, baseUrl, null, auth, authInput, card), handling)

    @Test
    fun a2aPackageRules() {
        assertNull(llm().a2aProblem())
        assertNull(llm().usableProblem())
        assertTrue(llm(protocols = listOf(A2A_PROTOCOL, "openai-chat")).a2aProblem()!!.contains("alone"))
        assertTrue(llm(tier = "sandbox-weights").a2aProblem()!!.contains("sandbox"))
        assertTrue(llm(baseUrl = "http://agent.example").a2aProblem()!!.contains("https"))
        assertTrue(llm(card = "https://elsewhere.example/card.json").a2aProblem()!!.contains("own origin"))
        assertTrue(llm(card = null).a2aProblem()!!.contains("own origin"))
        assertTrue(llm(auth = "oauth").a2aProblem()!!.contains("unknown auth"))
        assertTrue(llm(auth = "required-bearer", authInput = "KEY").a2aProblem()!!.contains("undeclared key"))
        assertNull(
            llm(auth = "required-bearer", authInput = "KEY", inputs = listOf(AzphaltLlmInput("KEY", password = true))).a2aProblem(),
        )
        assertTrue(llm(handling = null).a2aProblem()!!.contains("prompts"))
    }

    @Test
    fun openAiPackagesStillGoThroughTheDirectRules() {
        val chat = AzphaltLlm(
            "endpoint", emptyList(),
            AzphaltLlmEndpoint(listOf("openai-chat"), "https://x.example/v1", "m", "none"),
            AzphaltLlmDataHandling(prompts = "logged"),
        )
        assertNull(chat.usableProblem())
    }

    // --- the endpoint must stay on the signed origin ---

    @Test
    fun cardUrlOnTheSignedOriginIsUsedAndOffOriginIsRefused() {
        val origin = "https://agent.example"
        assertEquals(
            "https://agent.example/rpc",
            A2aProtocol.endpointFrom(obj("""{"url":"https://agent.example/rpc"}"""), "https://agent.example/a2a", origin),
        )
        assertEquals(
            "https://agent.example/a2a",
            A2aProtocol.endpointFrom(obj("{}"), "https://agent.example/a2a", origin),
        )
        val moved = assertThrows(IllegalArgumentException::class.java) {
            A2aProtocol.endpointFrom(obj("""{"url":"https://evil.example/rpc"}"""), "https://agent.example/a2a", origin)
        }
        assertTrue(moved.message!!.contains("off the signed origin"))
    }

    @Test
    fun declaredSecurityNeedsAKey() {
        A2aProtocol.requireCredentialsIfDeclared(obj("{}"), "")
        A2aProtocol.requireCredentialsIfDeclared(obj("""{"security":[{"bearer":[]}]}"""), "k")
        assertThrows(IllegalStateException::class.java) {
            A2aProtocol.requireCredentialsIfDeclared(obj("""{"security":[{"bearer":[]}]}"""), "")
        }
        assertThrows(IllegalStateException::class.java) {
            A2aProtocol.requireCredentialsIfDeclared(obj("""{"securitySchemes":{"b":{"type":"http"}}}"""), " ")
        }
    }

    // --- requests ---

    @Test
    fun transcriptLabelsEarlierTurns() {
        assertEquals("hi", A2aProtocol.transcript(listOf(ChatMessage("user", "hi"))))
        assertEquals(
            "User: a\n\nAssistant: b\n\nUser: c",
            A2aProtocol.transcript(listOf(ChatMessage("user", "a"), ChatMessage("model", "b"), ChatMessage("user", "c"))),
        )
        assertThrows(IllegalStateException::class.java) { A2aProtocol.transcript(emptyList()) }
    }

    @Test
    fun sendRequestIsAJsonRpcMessageSend() {
        val req = A2aProtocol.sendRequest("1", "m1", "hello")
        assertEquals("2.0", req["jsonrpc"].toString().trim('"'))
        assertEquals("message/send", req["method"].toString().trim('"'))
        assertTrue(req.toString().contains("\"text\":\"hello\""))
        assertTrue(A2aProtocol.getTaskRequest("2", "t9").toString().contains("tasks/get"))
    }

    // --- replies (all untrusted) ---

    @Test
    fun aMessageReplyYieldsItsText() {
        val reply = obj("""{"result":{"kind":"message","role":"agent","parts":[{"kind":"text","text":"a"},{"kind":"file"},{"kind":"text","text":"b"}]}}""")
        assertEquals(A2aOutcome.Text("a\nb"), A2aProtocol.parseResult(reply))
    }

    @Test
    fun aRunningTaskIsPolledAndACompletedOneReadsItsArtifacts() {
        val running = obj("""{"result":{"kind":"task","id":"t1","status":{"state":"working"}}}""")
        assertEquals(A2aOutcome.Pending("t1"), A2aProtocol.parseResult(running))
        val done = obj(
            """{"result":{"kind":"task","id":"t1","status":{"state":"completed"},
               "artifacts":[{"parts":[{"kind":"text","text":"answer"}]}]}}""",
        )
        assertEquals(A2aOutcome.Text("answer"), A2aProtocol.parseResult(done))
    }

    @Test
    fun anInputRequiredTaskReturnsTheAgentsQuestion() {
        val asking = obj(
            """{"result":{"kind":"task","id":"t1","status":{"state":"input-required",
               "message":{"parts":[{"kind":"text","text":"Which file?"}]}}}}""",
        )
        assertEquals(A2aOutcome.Text("Which file?"), A2aProtocol.parseResult(asking))
    }

    @Test
    fun failuresAndErrorsAreFailures() {
        assertEquals(
            A2aOutcome.Failed("boom"),
            A2aProtocol.parseResult(obj("""{"error":{"code":-1,"message":"boom"}}""")),
        )
        assertEquals(
            A2aOutcome.Failed("nope"),
            A2aProtocol.parseResult(
                obj("""{"result":{"kind":"task","id":"t","status":{"state":"failed","message":{"parts":[{"kind":"text","text":"nope"}]}}}}"""),
            ),
        )
        assertTrue(A2aProtocol.parseResult(obj("{}")) is A2aOutcome.Failed)
        assertTrue(A2aProtocol.parseResult(obj("""{"result":{"kind":"message","parts":[]}}""")) is A2aOutcome.Failed)
        assertThrows(IllegalStateException::class.java) { A2aProtocol.parseObject("[1]") }
        assertThrows(IllegalStateException::class.java) { A2aProtocol.parseObject("not json") }
    }
}
