package org.oncraft.ai.openai

import org.oncraft.core.errors.Result

/**
 * Stable, machine-readable failures raised by the OpenAI-compatible adapter.
 *
 * Enum names are part of the public contract. Human-readable exception messages are diagnostic
 * and must not be parsed. Commands, API keys, Authorization headers and tool arguments never
 * appear in messages produced by this module.
 */
enum class OpenAiErrorCode {
    /** The endpoint is remote (not loopback) and no API key was configured. */
    MISSING_API_KEY,

    /** Base URL, model, timeout, body limit or tool-call limit is invalid. */
    INVALID_CONFIG,

    /** The provider-neutral request cannot be mapped to a Chat Completions request. */
    INVALID_REQUEST,

    /** Transport failed or the endpoint returned a non-auth, non-rate-limit HTTP status. */
    HTTP_ERROR,

    /** The endpoint returned HTTP 401 or 403. */
    AUTH_ERROR,

    /** The endpoint returned HTTP 429. */
    RATE_LIMITED,

    /** The configured request/connect timeout elapsed. */
    TIMEOUT,

    /** A success response or stream event is empty, malformed or violates the contract. */
    INVALID_RESPONSE,

    /** The coroutine or calling thread was cancelled before the exchange completed. */
    CANCELLED,
}

/**
 * Adapter failure. It flows through [Result.Failure] like every other engine error.
 *
 * [httpStatus] is populated only when an HTTP response was actually received. The message never
 * contains request headers, the API key, the request body or full tool arguments.
 */
class OpenAiException(
    val code: OpenAiErrorCode,
    message: String,
    val httpStatus: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /** Stable textual form of [code], convenient for logs. */
    val stableCode: String get() = code.name
}

internal fun invalidConfig(message: String): Nothing =
    throw OpenAiException(OpenAiErrorCode.INVALID_CONFIG, message)

internal fun invalidRequest(message: String): Nothing =
    throw OpenAiException(OpenAiErrorCode.INVALID_REQUEST, message)

internal fun invalidResponse(message: String): Nothing =
    throw OpenAiException(OpenAiErrorCode.INVALID_RESPONSE, message)

internal fun statusException(status: Int): OpenAiException {
    val code = when (status) {
        401, 403 -> OpenAiErrorCode.AUTH_ERROR
        429 -> OpenAiErrorCode.RATE_LIMITED
        else -> OpenAiErrorCode.HTTP_ERROR
    }
    val label = when (code) {
        OpenAiErrorCode.AUTH_ERROR -> "authentication failed"
        OpenAiErrorCode.RATE_LIMITED -> "rate limited"
        else -> "request failed"
    }
    return OpenAiException(
        code = code,
        message = "OpenAI endpoint returned HTTP $status ($label)",
        httpStatus = status,
    )
}
