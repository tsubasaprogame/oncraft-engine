package org.oncraft.ai

import org.oncraft.core.errors.Result

/**
 * Boundary implemented by concrete model adapters.
 *
 * `:ai-core` ships no network client and no model. Later adapter modules (`:ai-openai`,
 * `:ai-onnx`, `:ai-llama`) implement this interface. Implementations must be safe to call from a
 * coroutine, must not mutate the request, and own their transport/inference timeouts.
 *
 * [stream] has a safe default: it performs one [complete] call and emits the final content once.
 * Adapters may override it with true token streaming. A default implementation is deliberately
 * included so the game and tests do not depend on a concrete provider.
 */
interface AiRuntime {
    /** Performs one completion. No retries, clock reads or RNG are implied. */
    suspend fun complete(request: AiRequest): Result<AiResponse>

    /**
     * Optional streaming entry point.
     *
     * The returned response is the same final response [complete] would return; `onDelta` is
     * called with incremental text. The default emits the whole content once and never calls the
     * callback on failure.
     */
    suspend fun stream(
        request: AiRequest,
        onDelta: (String) -> Unit,
    ): Result<AiResponse> = when (val result = complete(request)) {
        is Result.Success -> {
            if (result.value.content.isNotEmpty()) onDelta(result.value.content)
            result
        }
        is Result.Failure -> result
    }
}
