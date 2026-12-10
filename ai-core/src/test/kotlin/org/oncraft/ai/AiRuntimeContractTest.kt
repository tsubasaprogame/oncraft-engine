package org.oncraft.ai

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AiRuntimeContractTest {

    private class CapturingRuntime(
        private val response: Result<AiResponse>,
    ) : AiRuntime {
        val requests = mutableListOf<AiRequest>()

        override suspend fun complete(request: AiRequest): Result<AiResponse> {
            requests += request
            return response
        }
    }

    @Test
    fun `a fake runtime captures the exact request without network or clock`() = runBlocking {
        val expected = AiResponse("captured", finishReason = AiFinishReason.STOP)
        val runtime = CapturingRuntime(Result.Success(expected))
        val request = AiRequest(
            model = "fake",
            messages = listOf(AiMessage(AiRole.USER, "hello")),
            tools = listOf(testTool("echo")),
            temperature = 0.0,
            maxTokens = 16,
        )

        val result = runtime.complete(request)

        assertEquals(expected, result.getOrThrow())
        assertEquals(listOf(request), runtime.requests)
    }

    @Test
    fun `default stream emits final content once`() = runBlocking {
        val runtime = CapturingRuntime(
            Result.Success(AiResponse("streamed", finishReason = AiFinishReason.STOP)),
        )
        val deltas = mutableListOf<String>()

        val result = runtime.stream(
            AiRequest(messages = listOf(AiMessage(AiRole.USER, "hello"))),
        ) { deltas += it }

        assertEquals("streamed", result.getOrThrow().content)
        assertEquals(listOf("streamed"), deltas)
    }

    @Test
    fun `default stream does not emit on failure`() = runBlocking {
        val runtime = CapturingRuntime(
            Result.Failure(AiException(AiErrorCode.INVALID_RESPONSE, "no model")),
        )
        val deltas = mutableListOf<String>()

        val result = runtime.stream(
            AiRequest(messages = listOf(AiMessage(AiRole.USER, "hello"))),
        ) { deltas += it }

        assertFailureCode(AiErrorCode.INVALID_RESPONSE, result)
        assertTrue(deltas.isEmpty())
    }
}
