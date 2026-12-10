package org.oncraft.ai

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeterministicAiRuntimeTest {

    private fun request(text: String, tools: List<AiToolDefinition> = emptyList()): AiRequest =
        AiRequest(
            messages = listOf(
                AiMessage(AiRole.SYSTEM, "system"),
                AiMessage(AiRole.USER, text),
            ),
            tools = tools,
        )

    @Test
    fun `default rules answer greetings status and help deterministically`() = runBlocking {
        val runtime = DeterministicAiRuntime()

        assertEquals(
            DeterministicAiRules.GREETING,
            runtime.complete(request("Hello there")).getOrThrow().content,
        )
        assertEquals(
            DeterministicAiRules.STATUS,
            runtime.complete(request("Ship status?")).getOrThrow().content,
        )
        assertEquals(
            DeterministicAiRules.FALLBACK,
            runtime.complete(request("Open the pod bay doors")).getOrThrow().content,
        )
    }

    @Test
    fun `blank or missing user input is handled`() = runBlocking {
        val runtime = DeterministicAiRuntime()

        assertEquals(
            DeterministicAiRules.READY,
            runtime.complete(request("   ")).getOrThrow().content,
        )
        assertEquals(
            DeterministicAiRules.READY,
            runtime.complete(AiRequest(messages = emptyList())).getOrThrow().content,
        )
    }

    @Test
    fun `help lists tools in request order`() = runBlocking {
        val runtime = DeterministicAiRuntime()
        val tools = listOf(testTool("scan"), testTool("plot"))

        val content = runtime.complete(request("What can you do?", tools)).getOrThrow().content

        assertTrue(content.contains("scan, plot"), content)
    }

    @Test
    fun `fallback responses are repeatable and never request tools`() = runBlocking {
        val runtime = DeterministicAiRuntime()
        val input = request("status report")

        val first = runtime.complete(input).getOrThrow()
        val second = runtime.complete(input).getOrThrow()

        assertEquals(first, second)
        assertEquals(AiFinishReason.STOP, first.finishReason)
        assertTrue(first.toolCalls.isEmpty())
    }

    @Test
    fun `custom rules replace defaults and run in order`() = runBlocking {
        val runtime = DeterministicAiRuntime(
            listOf(
                KeywordDeterministicRule("custom", listOf("jump"), { "Jumping." }),
                KeywordDeterministicRule("second", listOf("jump"), { "Never reached." }),
            ),
        )

        assertEquals("Jumping.", runtime.complete(request("jump now")).getOrThrow().content)
        assertEquals(
            DeterministicAiRules.FALLBACK,
            runtime.complete(request("hello")).getOrThrow().content,
        )
    }

    @Test
    fun `whole-word matching does not trigger on substrings`() = runBlocking {
        val runtime = DeterministicAiRuntime()

        // "this" contains "hi" but is not a greeting.
        assertEquals(
            DeterministicAiRules.FALLBACK,
            runtime.complete(request("this is a ship")).getOrThrow().content,
        )
    }
}
