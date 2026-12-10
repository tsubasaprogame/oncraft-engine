package org.oncraft.ai

import com.fasterxml.jackson.databind.JsonNode
import org.oncraft.core.errors.Result

/**
 * Deterministic tool-calling loop.
 *
 * For each model iteration the orchestrator:
 * 1. builds a request from [AiConversation] with the registry's tool schemas;
 * 2. calls [AiRuntime.complete];
 * 3. validates every returned tool call before side effects;
 * 4. executes calls in response order, then appends one ASSISTANT message and one TOOL message
 *    per call to the conversation;
 * 5. repeats until the model returns no tool calls or [maxIterations] is reached.
 *
 * A final iteration that still requests tools fails with [AiErrorCode.ITERATION_LIMIT] *without*
 * executing those calls, so a bounded loop cannot trigger unbounded tool side effects.
 *
 * No clock, RNG or network is used here. Model adapters own transport and timeouts.
 */
class AiOrchestrator(
    private val runtime: AiRuntime,
    private val registry: AiToolRegistry,
    val maxIterations: Int = DEFAULT_MAX_ITERATIONS,
) {
    init {
        require(maxIterations >= 1) { "maxIterations must be >= 1, got $maxIterations" }
    }

    /**
     * Runs the loop against [conversation], mutating it with assistant/tool messages on success.
     * Returns the final response that carried no tool calls.
     */
    suspend fun run(
        conversation: AiConversation,
        model: String? = null,
        temperature: Double? = null,
        maxTokens: Int? = null,
    ): Result<AiResponse> {
        for (iteration in 1..maxIterations) {
            val request = when (
                val built = conversation.toRequest(
                    model = model,
                    tools = registry.definitions(),
                    temperature = temperature,
                    maxTokens = maxTokens,
                )
            ) {
                is Result.Success -> built.value
                is Result.Failure -> return built
            }

            val response = when (val completed = runtime.complete(request)) {
                is Result.Success -> completed.value
                is Result.Failure -> return completed
            }

            if (response.finishReason == AiFinishReason.TOOL_CALLS && response.toolCalls.isEmpty()) {
                return aiFailure(
                    AiErrorCode.INVALID_RESPONSE,
                    "Runtime reported finish reason TOOL_CALLS without any tool calls",
                )
            }

            if (response.toolCalls.isEmpty()) {
                conversation.append(AiMessage(AiRole.ASSISTANT, response.content))
                return Result.Success(response)
            }

            when (val validation = registry.validateCalls(response.toolCalls)) {
                is Result.Success -> Unit
                is Result.Failure -> return validation
            }

            if (iteration == maxIterations) {
                return aiFailure(
                    AiErrorCode.ITERATION_LIMIT,
                    "Tool loop reached maxIterations=$maxIterations while the model still requested tools",
                )
            }

            // Execute the whole batch before touching the conversation. A handler failure leaves
            // the transcript consistent even though a successful earlier tool may have had side
            // effects; tools are expected to be safe to repeat or guarded by the caller.
            val outputs = ArrayList<Pair<AiToolCall, JsonNode>>(response.toolCalls.size)
            for (call in response.toolCalls) {
                val output = when (val executed = registry.execute(call)) {
                    is Result.Success -> executed.value
                    is Result.Failure -> return executed
                }
                outputs += call to output
            }

            conversation.append(AiMessage(AiRole.ASSISTANT, response.content))
            for ((call, output) in outputs) {
                conversation.append(
                    AiMessage(
                        role = AiRole.TOOL,
                        content = output.toString(),
                        name = call.name,
                        toolCallId = call.id,
                    ),
                )
            }
        }

        // The loop always returns from inside; this is a defensive fallback.
        return aiFailure(
            AiErrorCode.ITERATION_LIMIT,
            "Tool loop exhausted maxIterations=$maxIterations",
        )
    }

    companion object {
        const val DEFAULT_MAX_ITERATIONS: Int = 4
    }
}
