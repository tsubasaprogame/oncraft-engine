package org.oncraft.ai.openai

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.ai.AiMessage
import org.oncraft.ai.AiRequest
import org.oncraft.ai.AiRole
import org.oncraft.ai.AiToolCall
import org.oncraft.ai.AiToolDefinition
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenAiRequestEncodingTest {

    private class Capture {
        @Volatile var method: String = ""
        @Volatile var path: String = ""
        @Volatile var body: String = ""
        @Volatile var authorization: String? = null
        @Volatile var contentType: String? = null
        @Volatile var accept: String? = null
    }

    private fun capturingServer(capture: Capture): TestServer = TestServer { exchange ->
        capture.method = exchange.requestMethod
        capture.path = exchange.requestURI.path
        capture.body = exchange.readBody()
        capture.authorization = exchange.requestHeaders.getFirst("Authorization")
        capture.contentType = exchange.requestHeaders.getFirst("Content-Type")
        capture.accept = exchange.requestHeaders.getFirst("Accept")
        exchange.respondJson(simpleResponse())
    }

    @Test
    fun `request body and headers are deterministic`() = runBlocking {
        val capture = Capture()
        TestServer { exchange ->
            capture.method = exchange.requestMethod
            capture.path = exchange.requestURI.path
            capture.body = exchange.readBody()
            capture.authorization = exchange.requestHeaders.getFirst("Authorization")
            capture.contentType = exchange.requestHeaders.getFirst("Content-Type")
            capture.accept = exchange.requestHeaders.getFirst("Accept")
            exchange.respondJson(simpleResponse())
        }.use { server ->
            val runtime = OpenAiRuntime(testConfig(server))

            val response = runtime.complete(
                AiRequest(
                    model = "override-model",
                    messages = listOf(
                        AiMessage(AiRole.SYSTEM, "system"),
                        AiMessage(AiRole.USER, "hello", name = "captain"),
                        AiMessage(AiRole.ASSISTANT, ""),
                        AiMessage(AiRole.TOOL, "result", toolCallId = "call_1"),
                    ),
                    temperature = 0.0,
                    maxTokens = 32,
                ),
            ).getOrThrow()

            assertEquals("ok", response.content)
            assertEquals("POST", capture.method)
            assertEquals("/v1/chat/completions", capture.path)
            assertEquals("Bearer sk-test", capture.authorization)
            assertEquals("application/json", capture.contentType)
            assertEquals("application/json", capture.accept)
            assertEquals(
                "{\"model\":\"override-model\"," +
                    "\"messages\":[" +
                    "{\"role\":\"system\",\"content\":\"system\"}," +
                    "{\"role\":\"user\",\"content\":\"hello\",\"name\":\"captain\"}," +
                    "{\"role\":\"assistant\",\"content\":\"\"}," +
                    "{\"role\":\"tool\",\"content\":\"result\",\"tool_call_id\":\"call_1\"}" +
                    "]," +
                    "\"temperature\":0.0," +
                    "\"max_tokens\":32}",
                capture.body,
            )
        }
    }

    @Test
    fun `tools and omitted sampling hints serialize in provider format`() = runBlocking {
        val capture = Capture()
        capturingServer(capture).use { server ->
            val runtime = OpenAiRuntime(testConfig(server))
            val schema = """{"type":"object","properties":{"sector":{"type":"integer"}},"required":["sector"]}"""

            runtime.complete(
                AiRequest(
                    messages = listOf(AiMessage(AiRole.USER, "hello")),
                    tools = listOf(
                        AiToolDefinition(
                            name = "scan",
                            description = "Scan a sector",
                            jsonSchema = schema,
                        ),
                    ),
                ),
            ).getOrThrow()

            assertEquals(
                "{\"model\":\"test-model\"," +
                    "\"messages\":[{\"role\":\"user\",\"content\":\"hello\"}]," +
                    "\"tools\":[{\"type\":\"function\",\"function\":{" +
                    "\"name\":\"scan\",\"description\":\"Scan a sector\"," +
                    "\"parameters\":$schema}}]}",
                capture.body,
            )
            assertFalse(capture.body.contains("temperature"))
            assertFalse(capture.body.contains("max_tokens"))
        }
    }

    @Test
    fun `assistant tool call history is emitted as a sidecar`() = runBlocking {
        val capture = Capture()
        capturingServer(capture).use { server ->
            val runtime = OpenAiRuntime(testConfig(server))
            val request = AiRequest(
                messages = listOf(
                    AiMessage(AiRole.USER, "check sector 7"),
                    AiMessage(AiRole.ASSISTANT, ""),
                    AiMessage(AiRole.TOOL, "42", toolCallId = "call_1"),
                ),
            )

            runtime.complete(
                request,
                listOf(
                    OpenAiAssistantToolCalls(
                        assistantMessageIndex = 1,
                        toolCalls = listOf(
                            AiToolCall("call_1", "scan", """{"sector":7}"""),
                        ),
                    ),
                ),
            ).getOrThrow()

            val root = OpenAiJson.mapper.readTree(capture.body)
            assertEquals("assistant", root.at("/messages/1/role").textValue())
            assertFalse(root.at("/messages/1").has("content"))
            assertEquals("function", root.at("/messages/1/tool_calls/0/type").textValue())
            assertEquals("call_1", root.at("/messages/1/tool_calls/0/id").textValue())
            assertEquals("scan", root.at("/messages/1/tool_calls/0/function/name").textValue())
            assertEquals(
                """{"sector":7}""",
                root.at("/messages/1/tool_calls/0/function/arguments").textValue(),
            )
            assertEquals("call_1", root.at("/messages/2/tool_call_id").textValue())
        }
    }

    @Test
    fun `request model overrides config and blank override is rejected before http`() = runBlocking {
        val capture = Capture()
        capturingServer(capture).use { server ->
            val runtime = OpenAiRuntime(testConfig(server, model = "config-model"))

            runtime.complete(
                AiRequest(
                    model = "request-model",
                    messages = listOf(AiMessage(AiRole.USER, "hi")),
                ),
            ).getOrThrow()
            assertEquals(
                "request-model",
                OpenAiJson.mapper.readTree(capture.body).get("model").textValue(),
            )

            val before = server.requests.get()
            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_REQUEST,
                runtime.complete(
                    AiRequest(
                        model = "   ",
                        messages = listOf(AiMessage(AiRole.USER, "hi")),
                    ),
                ),
            )
            assertEquals(before, server.requests.get())
        }
    }

    @Test
    fun `invalid tool schemas fail before http`() = runBlocking {
        TestServer { exchange -> exchange.respondJson(simpleResponse()) }.use { server ->
            val runtime = OpenAiRuntime(testConfig(server))

            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_REQUEST,
                runtime.complete(
                    AiRequest(
                        messages = listOf(AiMessage(AiRole.USER, "hi")),
                        tools = listOf(AiToolDefinition("broken", "Broken", "{not json")),
                    ),
                ),
            )
            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_REQUEST,
                runtime.complete(
                    AiRequest(
                        messages = listOf(AiMessage(AiRole.USER, "hi")),
                        tools = listOf(AiToolDefinition("array", "Array", "[]")),
                    ),
                ),
            )
            assertEquals(0, server.requests.get())
        }
    }

    @Test
    fun `invalid sampling hints and tool messages fail before http`() = runBlocking {
        TestServer { exchange -> exchange.respondJson(simpleResponse()) }.use { server ->
            val runtime = OpenAiRuntime(testConfig(server))

            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_REQUEST,
                runtime.complete(
                    AiRequest(
                        messages = listOf(AiMessage(AiRole.USER, "hi")),
                        temperature = 2.5,
                    ),
                ),
            )
            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_REQUEST,
                runtime.complete(
                    AiRequest(
                        messages = listOf(AiMessage(AiRole.USER, "hi")),
                        maxTokens = 0,
                    ),
                ),
            )
            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_REQUEST,
                runtime.complete(
                    AiRequest(messages = listOf(AiMessage(AiRole.TOOL, "result"))),
                ),
            )
            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_REQUEST,
                runtime.complete(AiRequest(messages = emptyList())),
            )
            assertEquals(0, server.requests.get())
        }
    }

    @Test
    fun `invalid assistant history is rejected before http`() = runBlocking {
        TestServer { exchange -> exchange.respondJson(simpleResponse()) }.use { server ->
            val runtime = OpenAiRuntime(testConfig(server))
            val request = AiRequest(
                messages = listOf(
                    AiMessage(AiRole.USER, "hi"),
                    AiMessage(AiRole.ASSISTANT, ""),
                ),
            )

            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_REQUEST,
                runtime.complete(
                    request,
                    listOf(
                        OpenAiAssistantToolCalls(
                            assistantMessageIndex = 0,
                            toolCalls = listOf(AiToolCall("call_1", "scan", "{}")),
                        ),
                    ),
                ),
            )
            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_REQUEST,
                runtime.complete(
                    request,
                    listOf(
                        OpenAiAssistantToolCalls(
                            assistantMessageIndex = 9,
                            toolCalls = listOf(AiToolCall("call_1", "scan", "{}")),
                        ),
                    ),
                ),
            )
            assertOpenAiFailure(
                OpenAiErrorCode.INVALID_REQUEST,
                runtime.complete(
                    request,
                    listOf(
                        OpenAiAssistantToolCalls(
                            assistantMessageIndex = 1,
                            toolCalls = listOf(AiToolCall("call_1", "scan", "[]")),
                        ),
                    ),
                ),
            )
            assertEquals(0, server.requests.get())
        }
    }

    @Test
    fun `keyless loopback endpoint sends no authorization header`() = runBlocking {
        val capture = Capture()
        capturingServer(capture).use { server ->
            val runtime = OpenAiRuntime(testConfig(server, apiKey = ""))

            runtime.complete(
                AiRequest(messages = listOf(AiMessage(AiRole.USER, "hi"))),
            ).getOrThrow()

            assertNull(capture.authorization)
        }
    }

    @Test
    fun `configured bearer key is present in the authorization header`() = runBlocking {
        val capture = Capture()
        capturingServer(capture).use { server ->
            val runtime = OpenAiRuntime(testConfig(server, apiKey = "sk-configured"))

            runtime.complete(
                AiRequest(messages = listOf(AiMessage(AiRole.USER, "hi"))),
            ).getOrThrow()

            assertEquals("Bearer sk-configured", capture.authorization)
            assertFalse(capture.body.contains("sk-configured"))
        }
    }

    @Test
    fun `assistant tool call replay requires arguments to be a json object`() = runBlocking {
        TestServer { exchange -> exchange.respondJson(simpleResponse()) }.use { server ->
            val runtime = OpenAiRuntime(testConfig(server))
            val request = AiRequest(
                messages = listOf(
                    AiMessage(AiRole.USER, "hi"),
                    AiMessage(AiRole.ASSISTANT, ""),
                ),
            )

            val failure = assertOpenAiFailure(
                OpenAiErrorCode.INVALID_REQUEST,
                runtime.complete(
                    request,
                    listOf(
                        OpenAiAssistantToolCalls(
                            assistantMessageIndex = 1,
                            toolCalls = listOf(AiToolCall("call_1", "scan", "not-json")),
                        ),
                    ),
                ),
            )
            assertTrue(failure.message.orEmpty().contains("not valid JSON"))
            assertEquals(0, server.requests.get())
        }
    }
}
