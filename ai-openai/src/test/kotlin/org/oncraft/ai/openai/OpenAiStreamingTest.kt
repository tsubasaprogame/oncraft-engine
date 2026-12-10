package org.oncraft.ai.openai

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.ai.AiFinishReason
import org.oncraft.ai.AiMessage
import org.oncraft.ai.AiRequest
import org.oncraft.ai.AiRole
import org.oncraft.ai.AiToolCall
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenAiStreamingTest {

    private fun request(): AiRequest =
        AiRequest(messages = listOf(AiMessage(AiRole.USER, "hello")))

    private fun contentStream(): String = sse(
        """{"choices":[{"delta":{"role":"assistant","content":""}}]}""",
        """{"choices":[{"delta":{"content":"Hel"}}]}""",
        """{"choices":[{"delta":{"content":"lo"}}]}""",
        """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
    )

    @Test
    fun `sse content deltas are emitted and assembled`() = runBlocking {
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondSse(contentStream(), delayMs = 0)
        }.use { server ->
            val runtime = OpenAiRuntime(testConfig(server))
            val deltas = mutableListOf<String>()

            val response = runtime.stream(request()) { deltas += it }.getOrThrow()

            assertEquals(listOf("Hel", "lo"), deltas)
            assertEquals("Hello", response.content)
            assertEquals(AiFinishReason.STOP, response.finishReason)
        }
    }

    @Test
    fun `sse parser handles lines split across reads`() = runBlocking {
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondSse(contentStream(), chunkSize = 7, delayMs = 1)
        }.use { server ->
            val runtime = OpenAiRuntime(testConfig(server))
            val deltas = mutableListOf<String>()

            val response = runtime.stream(request()) { deltas += it }.getOrThrow()

            assertEquals(listOf("Hel", "lo"), deltas)
            assertEquals("Hello", response.content)
        }
    }

    @Test
    fun `comments event fields and data without a space are tolerated`() = runBlocking {
        val payload = buildString {
            append(": keep-alive\n\n")
            append("event: message\n")
            append("id: 1\n")
            append("data:{\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n\n")
            append("data: [DONE]\n\n")
        }
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondSse(payload, delayMs = 0)
        }.use { server ->
            val deltas = mutableListOf<String>()

            val response = OpenAiRuntime(testConfig(server))
                .stream(request()) { deltas += it }
                .getOrThrow()

            assertEquals(listOf("Hi"), deltas)
            assertEquals("Hi", response.content)
        }
    }

    @Test
    fun `tool call fragments are assembled by index`() = runBlocking {
        val payload = sse(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"scan","arguments":"{\"sec"}}]}}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"tor\":7}"}}]}}]}""",
            """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
        )
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondSse(payload, delayMs = 0)
        }.use { server ->
            val deltas = mutableListOf<String>()

            val response = OpenAiRuntime(testConfig(server))
                .stream(request()) { deltas += it }
                .getOrThrow()

            assertTrue(deltas.isEmpty())
            assertEquals("", response.content)
            assertEquals(
                listOf(AiToolCall("call_1", "scan", """{"sector":7}""")),
                response.toolCalls,
            )
            assertEquals(AiFinishReason.TOOL_CALLS, response.finishReason)
        }
    }

    @Test
    fun `interleaved tool call fragments are ordered by index`() = runBlocking {
        val payload = sse(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"scan","arguments":"{\"a\":"}}]}}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":1,"id":"call_2","function":{"name":"plot","arguments":"{\"b\":"}}]}}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":1,"function":{"arguments":"2}"}}]}}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"1}"}}]}}]}""",
            """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
        )
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondSse(payload, chunkSize = 11, delayMs = 0)
        }.use { server ->
            val response = OpenAiRuntime(testConfig(server))
                .stream(request()) {}
                .getOrThrow()

            assertEquals(
                listOf(
                    AiToolCall("call_1", "scan", """{"a":1}"""),
                    AiToolCall("call_2", "plot", """{"b":2}"""),
                ),
                response.toolCalls,
            )
        }
    }

    @Test
    fun `streamed response equals the non-streamed mapping`() = runBlocking {
        val nonStreamedJson =
            """{"choices":[{"message":{"content":"Hello"},"finish_reason":"stop"}]}"""
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondSse(contentStream(), delayMs = 0)
        }.use { server ->
            val config = testConfig(server)
            val expected = OpenAiResponseMapper(config).parse(nonStreamedJson.toByteArray())

            val actual = OpenAiRuntime(config).stream(request()) {}.getOrThrow()

            assertEquals(expected, actual)
        }
    }

    @Test
    fun `stream request sets stream true and asks for event stream`() = runBlocking {
        var body = ""
        var accept: String? = null
        TestServer { exchange ->
            body = exchange.readBody()
            accept = exchange.requestHeaders.getFirst("Accept")
            exchange.respondSse(contentStream(), delayMs = 0)
        }.use { server ->
            OpenAiRuntime(testConfig(server)).stream(request()) {}.getOrThrow()

            assertTrue(body.contains("\"stream\":true"))
            assertEquals("text/event-stream", accept)
            assertFalse(body.contains("\"stream\":false"))
        }
    }

    @Test
    fun `malformed stream data fails with invalid response`() = runBlocking {
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondSse(sse("{bad"), delayMs = 0)
        }.use { server ->
            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_RESPONSE,
                OpenAiRuntime(testConfig(server)).stream(request()) {},
            )
        }
    }

    @Test
    fun `missing done marker fails instead of returning partial content`() = runBlocking {
        val payload = "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n"
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondSse(payload, delayMs = 0)
        }.use { server ->
            val deltas = mutableListOf<String>()

            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_RESPONSE,
                OpenAiRuntime(testConfig(server)).stream(request()) { deltas += it },
            )
            assertEquals(listOf("partial"), deltas)
        }
    }

    @Test
    fun `stream containing only done is invalid`() = runBlocking {
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondSse("data: [DONE]\n\n", delayMs = 0)
        }.use { server ->
            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_RESPONSE,
                OpenAiRuntime(testConfig(server)).stream(request()) {},
            )
        }
    }

    @Test
    fun `stream http errors map to auth error`() = runBlocking {
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondJson("""{"error":{"message":"bad key"}}""", 401)
        }.use { server ->
            assertOpenAiFailure(
                OpenAiErrorCode.AUTH_ERROR,
                OpenAiRuntime(testConfig(server)).stream(request()) {},
            )
        }
    }

    @Test
    fun `oversized stream fails before completion`() = runBlocking {
        val payload = sse(
            """{"choices":[{"delta":{"content":"${"x".repeat(4096)}"}}]}""",
            """{"choices":[{"delta":{},"finish_reason":"stop"}]}""",
        )
        TestServer { exchange ->
            exchange.readBody()
            exchange.respondSse(payload, delayMs = 0)
        }.use { server ->
            val failure = assertOpenAiFailure(
                OpenAiErrorCode.INVALID_RESPONSE,
                OpenAiRuntime(testConfig(server, maxResponseBytes = 128)).stream(request()) {},
            )
            assertTrue(failure.message.orEmpty().contains("exceeds"))
        }
    }
}
