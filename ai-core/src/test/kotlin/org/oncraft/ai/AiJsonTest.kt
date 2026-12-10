package org.oncraft.ai

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AiJsonTest {

    @Test
    fun `messages round-trip including tool metadata`() {
        val message = AiMessage(
            role = AiRole.TOOL,
            content = "{\"ok\":true}",
            name = "scan",
            toolCallId = "call-1",
        )

        val json = AiJson.encodeMessage(message).getOrThrow()
        val decoded = AiJson.decodeMessage(json).getOrThrow()

        assertEquals(message, decoded)
        assertEquals(json, AiJson.encodeMessage(decoded).getOrThrow())
    }

    @Test
    fun `tool calls round-trip`() {
        val call = AiToolCall("call-1", "scan", """{"sector":7}""")

        val json = AiJson.encodeToolCall(call).getOrThrow()

        assertEquals(call, AiJson.decodeToolCall(json).getOrThrow())
    }

    @Test
    fun `responses round-trip with tool calls`() {
        val response = AiResponse(
            content = "",
            toolCalls = listOf(
                AiToolCall("call-1", "scan", """{"sector":7}"""),
                AiToolCall("call-2", "plot", """{"x":1,"y":2}"""),
            ),
            finishReason = AiFinishReason.TOOL_CALLS,
        )

        val json = AiJson.encodeResponse(response).getOrThrow()
        val decoded = AiJson.decodeResponse(json).getOrThrow()

        assertEquals(response, decoded)
        assertEquals(json, AiJson.encodeResponse(decoded).getOrThrow())
    }

    @Test
    fun `requests round-trip and never serialize handlers`() {
        val request = AiRequest(
            model = "fake",
            messages = listOf(
                AiMessage(AiRole.SYSTEM, "system"),
                AiMessage(AiRole.USER, "hello"),
            ),
            tools = listOf(testTool("echo")),
            temperature = 0.25,
            maxTokens = 64,
        )

        val json = AiJson.encodeRequest(request).getOrThrow()
        assertFalse(json.contains("handler"), json)
        val decoded = AiJson.decodeRequest(json).getOrThrow()

        assertEquals(request.model, decoded.model)
        assertEquals(request.messages, decoded.messages)
        assertEquals(request.temperature, decoded.temperature)
        assertEquals(request.maxTokens, decoded.maxTokens)
        assertEquals(
            request.tools.map { listOf(it.name, it.description, it.jsonSchema) },
            decoded.tools.map { listOf(it.name, it.description, it.jsonSchema) },
        )
        assertEquals(json, AiJson.encodeRequest(decoded).getOrThrow())
    }

    @Test
    fun `decoded tool definitions have no executable handler bound`() = runBlocking {
        val tool = testTool("echo")
        val decoded = AiJson.decodeToolDefinition(
            AiJson.encodeToolDefinition(tool).getOrThrow(),
        ).getOrThrow()

        assertEquals(tool.name, decoded.name)
        assertEquals(tool.description, decoded.description)
        assertEquals(tool.jsonSchema, decoded.jsonSchema)
        assertFailureCode(
            AiErrorCode.TOOL_HANDLER_UNAVAILABLE,
            decoded.handler(emptyMap()),
        )
    }

    @Test
    fun `unknown fields are ignored and a supplied handler field is not trusted`() {
        val json = AiJson.encodeToolDefinition(testTool("echo")).getOrThrow()
            .replaceFirst("{", """{"futureField":1,"handler":"arbitrary",""")

        val decoded = AiJson.decodeToolDefinition(json).getOrThrow()

        assertEquals("echo", decoded.name)
        assertFailureCode(
            AiErrorCode.TOOL_HANDLER_UNAVAILABLE,
            runBlocking { decoded.handler(emptyMap()) },
        )
    }

    @Test
    fun `invalid and blank JSON fail with a stable code`() {
        assertFailureCode(AiErrorCode.INVALID_JSON, AiJson.decodeMessage("{bad"))
        assertFailureCode(AiErrorCode.INVALID_JSON, AiJson.decodeRequest(""))
        assertFailureCode(AiErrorCode.INVALID_JSON, AiJson.decodeResponse("[]"))
    }

    @Test
    fun `request decode rejects unknown role values`() {
        val json = """{"messages":[{"role":"NARRATOR","content":"hi"}]}"""

        val result = AiJson.decodeRequest(json)

        assertTrue(result is Result.Failure)
        assertFailureCode(AiErrorCode.INVALID_JSON, result)
    }

    @Test
    fun `encoded null optional fields are omitted`() {
        val json = AiJson.encodeMessage(AiMessage(AiRole.USER, "hi")).getOrThrow()

        assertEquals("""{"role":"USER","content":"hi"}""", json)
        assertFalse(json.contains("null"), json)
    }
}
