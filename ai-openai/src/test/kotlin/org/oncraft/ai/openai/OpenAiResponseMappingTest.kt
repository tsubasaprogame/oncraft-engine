package org.oncraft.ai.openai

import org.junit.jupiter.api.Test
import org.oncraft.ai.AiFinishReason
import org.oncraft.ai.AiToolCall
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class OpenAiResponseMappingTest {

    private val config = OpenAiConfig(
        "http://127.0.0.1:1/v1",
        apiKey = "sk-test",
        model = "test-model",
    )

    private fun parse(payload: String) =
        OpenAiResponseMapper(config).parse(payload.toByteArray())

    private fun assertInvalid(payload: String) {
        val exception = assertFailsWith<OpenAiException> { parse(payload) }
        assertEquals(OpenAiErrorCode.INVALID_RESPONSE, exception.code, exception.message)
    }

    @Test
    fun `text content and stop finish reason map`() {
        val response = parse(
            """{"choices":[{"message":{"role":"assistant","content":"All systems nominal."},"finish_reason":"stop"}]}""",
        )

        assertEquals("All systems nominal.", response.content)
        assertEquals(emptyList(), response.toolCalls)
        assertEquals(AiFinishReason.STOP, response.finishReason)
    }

    @Test
    fun `content array is concatenated safely`() {
        val response = parse(
            """{"choices":[{"message":{"content":[{"type":"text","text":"Hel"},{"type":"text","text":"lo"}]},"finish_reason":"stop"}]}""",
        )

        assertEquals("Hello", response.content)
        assertEquals(AiFinishReason.STOP, response.finishReason)
    }

    @Test
    fun `tool calls preserve arguments as a json string`() {
        val response = parse(
            """{"choices":[{"message":{"content":null,"tool_calls":[
                {"id":"call_1","type":"function","function":{"name":"scan","arguments":"{\"sector\":7}"}},
                {"id":"call_2","type":"function","function":{"name":"plot","arguments":"{\"x\":1,\"y\":2}"}}
            ]},"finish_reason":"tool_calls"}]}""",
        )

        assertEquals("", response.content)
        assertEquals(
            listOf(
                AiToolCall("call_1", "scan", """{"sector":7}"""),
                AiToolCall("call_2", "plot", """{"x":1,"y":2}"""),
            ),
            response.toolCalls,
        )
        assertEquals(AiFinishReason.TOOL_CALLS, response.finishReason)
    }

    @Test
    fun `missing and blank tool arguments become an empty object`() {
        val response = parse(
            """{"choices":[{"message":{"tool_calls":[
                {"id":"call_1","function":{"name":"scan"}},
                {"id":"call_2","function":{"name":"scan","arguments":""}}
            ]},"finish_reason":"tool_calls"}]}""",
        )

        assertEquals(listOf("{}", "{}"), response.toolCalls.map { it.argumentsJson })
    }

    @Test
    fun `finish reasons map and unknown values become error`() {
        fun finish(reason: String): AiFinishReason = parse(
            """{"choices":[{"message":{"content":"x"},"finish_reason":"$reason"}]}""",
        ).finishReason

        fun finishToolCalls(reason: String): AiFinishReason = parse(
            """{"choices":[{"message":{"content":"x","tool_calls":[{"id":"c","function":{"name":"scan","arguments":"{}"}}]},"finish_reason":"$reason"}]}""",
        ).finishReason

        assertEquals(AiFinishReason.STOP, finish("stop"))
        assertEquals(AiFinishReason.TOOL_CALLS, finishToolCalls("tool_calls"))
        assertEquals(AiFinishReason.TOOL_CALLS, finishToolCalls("function_call"))
        assertEquals(AiFinishReason.LENGTH, finish("length"))
        assertEquals(AiFinishReason.CONTENT_FILTER, finish("content_filter"))
        assertEquals(AiFinishReason.ERROR, finish("future_reason"))
    }

    @Test
    fun `nil finish reason falls back to tool calls or stop`() {
        val withCalls = parse(
            """{"choices":[{"message":{"tool_calls":[{"id":"c","function":{"name":"scan","arguments":"{}"}}]}}]}""",
        )
        assertEquals(AiFinishReason.TOOL_CALLS, withCalls.finishReason)

        val withoutCalls = parse(
            """{"choices":[{"message":{"content":"hello"},"finish_reason":null}]}""",
        )
        assertEquals(AiFinishReason.STOP, withoutCalls.finishReason)
    }

    @Test
    fun `empty and malformed responses fail with invalid response`() {
        assertInvalid("")
        assertInvalid("{bad")
        assertInvalid("[]")
        assertInvalid("""{"choices":[]}""")
        assertInvalid("""{"choices":[{"finish_reason":"stop"}]}""")
        assertInvalid("""{"choices":[{"message":{"content":"x"}}],"error":{"code":"boom"}}""")
    }

    @Test
    fun `empty completion fails instead of returning partial success`() {
        assertInvalid("""{"choices":[{"message":{"content":null},"finish_reason":"stop"}]}""")
        assertInvalid("""{"choices":[{"message":{"content":""},"finish_reason":"length"}]}""")
        assertInvalid("""{"choices":[{"message":{"content":"x"},"finish_reason":"tool_calls"}]}""")
    }

    @Test
    fun `malformed content and finish reason types fail`() {
        assertInvalid("""{"choices":[{"message":{"content":42},"finish_reason":"stop"}]}""")
        assertInvalid("""{"choices":[{"message":{"content":[{"text":42}]},"finish_reason":"stop"}]}""")
        assertInvalid("""{"choices":[{"message":{"content":[42]},"finish_reason":"stop"}]}""")
        assertInvalid("""{"choices":[{"message":{"content":"x"},"finish_reason":7}]}""")
    }

    @Test
    fun `malformed tool calls fail`() {
        assertInvalid(
            """{"choices":[{"message":{"tool_calls":[{"function":{"name":"scan"}}]},"finish_reason":"tool_calls"}]}""",
        )
        assertInvalid(
            """{"choices":[{"message":{"tool_calls":[{"id":"c","function":{"arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""",
        )
        assertInvalid(
            """{"choices":[{"message":{"tool_calls":[{"id":"c","type":"other","function":{"name":"scan"}}]},"finish_reason":"tool_calls"}]}""",
        )
        assertInvalid(
            """{"choices":[{"message":{"tool_calls":[{"id":"c","function":{"name":"scan","arguments":{}}}]},"finish_reason":"tool_calls"}]}""",
        )
    }

    @Test
    fun `tool call count is bounded`() {
        val bounded = OpenAiConfig(
            baseUrl = "http://127.0.0.1:1/v1",
            model = "m",
            apiKey = "k",
            maxToolCalls = 1,
        )
        val payload = """{"choices":[{"message":{"tool_calls":[
            {"id":"c1","function":{"name":"scan","arguments":"{}"}},
            {"id":"c2","function":{"name":"scan","arguments":"{}"}}
        ]},"finish_reason":"tool_calls"}]}"""

        val exception = assertFailsWith<OpenAiException> {
            OpenAiResponseMapper(bounded).parse(payload.toByteArray())
        }
        assertEquals(OpenAiErrorCode.INVALID_RESPONSE, exception.code)
        assertEquals(null, exception.httpStatus)
    }
}
