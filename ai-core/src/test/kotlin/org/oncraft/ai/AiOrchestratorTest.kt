package org.oncraft.ai

import com.fasterxml.jackson.databind.node.TextNode
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AiOrchestratorTest {

    private fun conversation(): AiConversation =
        AiConversation(systemPrompt = "system", maxEstimatedTokens = 4096).apply {
            append(AiMessage(AiRole.USER, "do it"))
        }

    private fun echoRegistry(onCall: (String) -> Unit = {}): AiToolRegistry {
        val registry = AiToolRegistry()
        registry.register(
            testTool("echo") { args ->
                val value = args["value"]?.textValue().orEmpty()
                onCall(value)
                Result.Success(TextNode.valueOf(value))
            },
        ).getOrThrow()
        return registry
    }

    private fun toolCallResponse(vararg calls: AiToolCall): Result<AiResponse> =
        Result.Success(
            AiResponse(
                content = "",
                toolCalls = calls.toList(),
                finishReason = AiFinishReason.TOOL_CALLS,
            ),
        )

    private fun finalResponse(content: String = "done"): Result<AiResponse> =
        Result.Success(AiResponse(content = content, finishReason = AiFinishReason.STOP))

    @Test
    fun `one tool call is executed and fed back before the final answer`() = runBlocking {
        val runtime = ScriptedRuntime(
            listOf(
                toolCallResponse(AiToolCall("c1", "echo", """{"value":"hello"}""")),
                finalResponse(),
            ),
        )
        val conversation = conversation()

        val result = AiOrchestrator(runtime, echoRegistry(), maxIterations = 4)
            .run(conversation)

        assertEquals("done", result.getOrThrow().content)
        assertEquals(2, runtime.requests.size)

        val first = runtime.requests[0]
        assertEquals(listOf(AiRole.SYSTEM, AiRole.USER), first.messages.map { it.role })
        assertEquals(listOf("echo"), first.tools.map { it.name })

        val second = runtime.requests[1]
        assertEquals(
            listOf(AiRole.SYSTEM, AiRole.USER, AiRole.ASSISTANT, AiRole.TOOL),
            second.messages.map { it.role },
        )
        val toolMessage = second.messages.last()
        assertEquals("echo", toolMessage.name)
        assertEquals("c1", toolMessage.toolCallId)
        assertEquals("\"hello\"", toolMessage.content)

        assertEquals(
            listOf(AiRole.USER, AiRole.ASSISTANT, AiRole.TOOL, AiRole.ASSISTANT),
            conversation.messages().map { it.role },
        )
        assertEquals("done", conversation.messages().last().content)
    }

    @Test
    fun `multiple tool calls execute in response order`() = runBlocking {
        val executed = mutableListOf<String>()
        val runtime = ScriptedRuntime(
            listOf(
                toolCallResponse(
                    AiToolCall("c1", "echo", """{"value":"first"}"""),
                    AiToolCall("c2", "echo", """{"value":"second"}"""),
                ),
                finalResponse(),
            ),
        )

        val result = AiOrchestrator(runtime, echoRegistry { executed += it }, maxIterations = 4)
            .run(conversation())

        assertTrue(result.isSuccess())
        assertEquals(listOf("first", "second"), executed)
        val toolMessages = runtime.requests[1].messages.filter { it.role == AiRole.TOOL }
        assertEquals(listOf("c1", "c2"), toolMessages.map { it.toolCallId })
        assertEquals(listOf("\"first\"", "\"second\""), toolMessages.map { it.content })
    }

    @Test
    fun `the final allowed iteration does not execute more tool calls`() = runBlocking {
        val executed = mutableListOf<String>()
        val runtime = ScriptedRuntime(
            listOf(
                toolCallResponse(AiToolCall("c1", "echo", """{"value":"one"}""")),
                toolCallResponse(AiToolCall("c2", "echo", """{"value":"two"}""")),
            ),
        )
        val conversation = conversation()

        val result = AiOrchestrator(runtime, echoRegistry { executed += it }, maxIterations = 2)
            .run(conversation)

        assertFailureCode(AiErrorCode.ITERATION_LIMIT, result)
        assertEquals(2, runtime.requests.size)
        assertEquals(listOf("one"), executed)
        assertEquals(
            listOf(AiRole.USER, AiRole.ASSISTANT, AiRole.TOOL),
            conversation.messages().map { it.role },
        )
    }

    @Test
    fun `handler failure stops the loop and leaves the transcript unchanged`() = runBlocking {
        val registry = AiToolRegistry()
        registry.register(
            testTool("echo") { Result.Failure(IllegalStateException("boom")) },
        ).getOrThrow()
        val runtime = ScriptedRuntime(
            listOf(toolCallResponse(AiToolCall("c1", "echo", """{"value":"x"}"""))),
        )
        val conversation = conversation()

        val result = AiOrchestrator(runtime, registry, maxIterations = 4).run(conversation)

        assertFailureCode(AiErrorCode.TOOL_HANDLER_FAILED, result)
        assertEquals(1, runtime.requests.size)
        assertEquals(listOf(AiRole.USER), conversation.messages().map { it.role })
    }

    @Test
    fun `invalid arguments fail before any assistant or tool message is appended`() = runBlocking {
        val runtime = ScriptedRuntime(
            listOf(toolCallResponse(AiToolCall("c1", "echo", "{bad"))),
        )
        val conversation = conversation()

        val result = AiOrchestrator(runtime, echoRegistry(), maxIterations = 4)
            .run(conversation)

        assertFailureCode(AiErrorCode.INVALID_TOOL_ARGUMENTS, result)
        assertEquals(1, conversation.messages().size)
    }

    @Test
    fun `unknown tools fail before execution`() = runBlocking {
        val runtime = ScriptedRuntime(
            listOf(toolCallResponse(AiToolCall("c1", "missing", "{}"))),
        )
        val conversation = conversation()

        val result = AiOrchestrator(runtime, echoRegistry(), maxIterations = 4)
            .run(conversation)

        assertFailureCode(AiErrorCode.UNKNOWN_TOOL, result)
        assertEquals(1, conversation.messages().size)
    }

    @Test
    fun `duplicate and missing tool call ids are rejected`() = runBlocking {
        val duplicateRuntime = ScriptedRuntime(
            listOf(
                toolCallResponse(
                    AiToolCall("same", "echo", "{}"),
                    AiToolCall("same", "echo", "{}"),
                ),
            ),
        )
        assertFailureCode(
            AiErrorCode.DUPLICATE_TOOL_CALL_ID,
            AiOrchestrator(duplicateRuntime, echoRegistry(), maxIterations = 4)
                .run(conversation()),
        )

        val missingIdRuntime = ScriptedRuntime(
            listOf(toolCallResponse(AiToolCall("", "echo", "{}"))),
        )
        assertFailureCode(
            AiErrorCode.MISSING_TOOL_CALL_ID,
            AiOrchestrator(missingIdRuntime, echoRegistry(), maxIterations = 4)
                .run(conversation()),
        )
    }

    @Test
    fun `a TOOL_CALLS response with no calls is invalid`() = runBlocking {
        val runtime = ScriptedRuntime(listOf(toolCallResponse()))
        val conversation = conversation()

        val result = AiOrchestrator(runtime, echoRegistry(), maxIterations = 4)
            .run(conversation)

        assertFailureCode(AiErrorCode.INVALID_RESPONSE, result)
        assertEquals(1, conversation.messages().size)
    }

    @Test
    fun `runtime failures are propagated unchanged`() = runBlocking {
        val runtime = ScriptedRuntime(
            listOf(Result.Failure(AiException(AiErrorCode.INVALID_RESPONSE, "adapter down"))),
        )

        val result = AiOrchestrator(runtime, echoRegistry(), maxIterations = 4)
            .run(conversation())

        assertFailureCode(AiErrorCode.INVALID_RESPONSE, result)
    }

    @Test
    fun `an assistant-only response is appended and returned`() = runBlocking {
        val runtime = ScriptedRuntime(listOf(finalResponse("plain answer")))
        val conversation = conversation()

        val response = AiOrchestrator(runtime, echoRegistry(), maxIterations = 4)
            .run(conversation)
            .getOrThrow()

        assertEquals("plain answer", response.content)
        assertEquals(AiFinishReason.STOP, response.finishReason)
        assertEquals("plain answer", conversation.messages().last().content)
        assertEquals(AiRole.ASSISTANT, conversation.messages().last().role)
    }
}
