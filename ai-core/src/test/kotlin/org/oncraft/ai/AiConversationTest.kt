package org.oncraft.ai

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class AiConversationTest {

    @Test
    fun `system prompt is always first followed by history in insertion order`() {
        val conversation = AiConversation(
            systemPrompt = "system",
            maxEstimatedTokens = 100,
        )
        conversation.append(AiMessage(AiRole.USER, "one"))
        conversation.append(AiMessage(AiRole.ASSISTANT, "two"))

        val request = conversation.toRequest().getOrThrow()

        assertEquals(
            listOf(AiRole.SYSTEM, AiRole.USER, AiRole.ASSISTANT),
            request.messages.map { it.role },
        )
        assertEquals(listOf("system", "one", "two"), request.messages.map { it.content })
    }

    @Test
    fun `history is bounded by message count`() {
        val conversation = AiConversation(
            systemPrompt = null,
            maxHistoryMessages = 2,
            maxEstimatedTokens = 100,
        )
        conversation.append(AiMessage(AiRole.USER, "one"))
        conversation.append(AiMessage(AiRole.ASSISTANT, "two"))
        conversation.append(AiMessage(AiRole.USER, "three"))

        assertEquals(listOf("two", "three"), conversation.messages().map { it.content })
    }

    @Test
    fun `token truncation drops oldest messages and keeps the newest`() {
        // system: 6 chars -> 2 + 4 overhead = 6 tokens.
        // "old"/"new": 3 chars -> 1 + 4 overhead = 5 tokens each.
        val conversation = AiConversation(
            systemPrompt = "system",
            maxEstimatedTokens = 11,
        )
        conversation.append(AiMessage(AiRole.USER, "old"))
        conversation.append(AiMessage(AiRole.USER, "new"))

        val request = conversation.toRequest().getOrThrow()

        assertEquals(listOf("system", "new"), request.messages.map { it.content })
    }

    @Test
    fun `truncation removes orphan tool results left without their assistant parent`() {
        val conversation = AiConversation(
            systemPrompt = "system",
            maxEstimatedTokens = 11,
            initialMessages = listOf(
                AiMessage(AiRole.ASSISTANT, "a"),
                AiMessage(AiRole.TOOL, "t", name = "echo", toolCallId = "c1"),
            ),
        )

        val request = conversation.toRequest().getOrThrow()

        assertEquals(listOf(AiRole.SYSTEM), request.messages.map { it.role })
        assertEquals(listOf("system"), request.messages.map { it.content })
    }

    @Test
    fun `oversized system prompt fails instead of silently dropping it`() {
        val conversation = AiConversation(
            systemPrompt = "x".repeat(100),
            maxEstimatedTokens = 10,
        )

        assertFailureCode(
            AiErrorCode.CONVERSATION_TOO_LARGE,
            conversation.toRequest(),
        )
    }

    @Test
    fun `oversized newest message fails instead of silently dropping history`() {
        val conversation = AiConversation(
            systemPrompt = "system",
            maxEstimatedTokens = 11,
        )
        conversation.append(AiMessage(AiRole.USER, "x".repeat(100)))

        assertFailureCode(
            AiErrorCode.CONVERSATION_TOO_LARGE,
            conversation.toRequest(),
        )
    }

    @Test
    fun `blank system prompt is omitted`() {
        val conversation = AiConversation(systemPrompt = "   ", maxEstimatedTokens = 100)
        conversation.append(AiMessage(AiRole.USER, "hello"))

        val request = conversation.toRequest().getOrThrow()

        assertEquals(listOf(AiRole.USER), request.messages.map { it.role })
        assertNull(request.messages.firstOrNull()?.takeIf { it.role == AiRole.SYSTEM })
    }

    @Test
    fun `request options and tools are carried through`() {
        val conversation = AiConversation(systemPrompt = "system", maxEstimatedTokens = 100)
        conversation.append(AiMessage(AiRole.USER, "hello"))
        val tool = testTool("echo")

        val request = conversation.toRequest(
            model = "local-test",
            tools = listOf(tool),
            temperature = 0.25,
            maxTokens = 128,
        ).getOrThrow()

        assertEquals("local-test", request.model)
        assertEquals(listOf("echo"), request.tools.map { it.name })
        assertEquals(0.25, request.temperature)
        assertEquals(128, request.maxTokens)
    }

    @Test
    fun `truncation is repeatable for identical conversations`() {
        val first = AiConversation(systemPrompt = "system", maxEstimatedTokens = 16)
        val second = AiConversation(systemPrompt = "system", maxEstimatedTokens = 16)
        val messages = listOf(
            AiMessage(AiRole.USER, "one"),
            AiMessage(AiRole.ASSISTANT, "two"),
            AiMessage(AiRole.USER, "three"),
        )
        first.appendAll(messages)
        second.appendAll(messages)

        assertEquals(first.toRequest().getOrThrow(), second.toRequest().getOrThrow())
        assertEquals(first.toRequest().getOrThrow(), first.toRequest().getOrThrow())
    }

    @Test
    fun `invalid temperature and token options are rejected`() {
        val conversation = AiConversation(systemPrompt = "system", maxEstimatedTokens = 100)

        assertFailureCode(
            AiErrorCode.INVALID_TEMPERATURE,
            conversation.toRequest(temperature = -0.1),
        )
        assertFailureCode(
            AiErrorCode.INVALID_TEMPERATURE,
            conversation.toRequest(temperature = Double.NaN),
        )
        assertFailureCode(
            AiErrorCode.INVALID_MAX_TOKENS,
            conversation.toRequest(maxTokens = 0),
        )
    }

    @Test
    fun `conversation limits must be positive`() {
        assertFailsWith<IllegalArgumentException> {
            AiConversation(maxHistoryMessages = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            AiConversation(maxEstimatedTokens = 0)
        }
    }
}
