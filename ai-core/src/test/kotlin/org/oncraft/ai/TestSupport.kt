package org.oncraft.ai

import com.fasterxml.jackson.databind.node.TextNode
import org.oncraft.core.errors.Result
import kotlin.test.assertEquals

internal const val EMPTY_OBJECT_SCHEMA: String =
    """{"type":"object","properties":{},"required":[]}"""

internal fun testTool(
    name: String,
    schema: String = EMPTY_OBJECT_SCHEMA,
    handler: AiToolHandler = { args -> Result.Success(TextNode.valueOf(args.keys.joinToString(","))) },
): AiToolDefinition = AiToolDefinition(
    name = name,
    description = "Test tool $name",
    jsonSchema = schema,
    handler = handler,
)

internal class ScriptedRuntime(
    responses: List<Result<AiResponse>>,
) : AiRuntime {
    private val script = ArrayDeque<Result<AiResponse>>().apply { addAll(responses) }
    val requests = mutableListOf<AiRequest>()

    override suspend fun complete(request: AiRequest): Result<AiResponse> {
        requests += request
        return if (script.isEmpty()) {
            Result.Failure(AiException(AiErrorCode.INVALID_RESPONSE, "Scripted runtime exhausted"))
        } else {
            script.removeFirst()
        }
    }
}

internal fun assertFailureCode(expected: AiErrorCode, result: Result<*>) {
    val failure = result as? Result.Failure
        ?: error("Expected failure $expected, got $result")
    val ai = failure.error as? AiException
        ?: error("Expected AiException, got ${failure.error}")
    assertEquals(expected, ai.code, "Unexpected code: ${ai.message}")
}
