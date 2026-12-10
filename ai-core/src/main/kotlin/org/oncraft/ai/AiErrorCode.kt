package org.oncraft.ai

/**
 * Stable, machine-readable failure codes for the AI runtime layer.
 *
 * Enum names are part of the public contract; callers may log or switch on them. Human-readable
 * exception messages are diagnostic and must not be parsed.
 */
enum class AiErrorCode {
    /** Input is not valid JSON or cannot be mapped to an AI model type. */
    INVALID_JSON,

    /** A request is structurally invalid (for example, a nonsense temperature). */
    INVALID_REQUEST,

    /** A runtime produced a response that violates the orchestration contract. */
    INVALID_RESPONSE,

    /** A tool definition is structurally invalid (blank name, bad name, blank description). */
    INVALID_TOOL,

    /** A tool with the same name is already registered. */
    DUPLICATE_TOOL,

    /** A tool call names a tool that is not registered. */
    UNKNOWN_TOOL,

    /** A tool is not present in the registry allowlist. */
    TOOL_NOT_ALLOWED,

    /** The tool's `jsonSchema` is not a valid JSON object or has an unsupported shape. */
    INVALID_TOOL_SCHEMA,

    /** Tool arguments are not a valid JSON object or do not match the declared schema. */
    INVALID_TOOL_ARGUMENTS,

    /** A declared required tool argument is absent. */
    MISSING_TOOL_ARGUMENT,

    /** Raw tool arguments exceed the configured byte budget. */
    ARGUMENTS_TOO_LARGE,

    /** A tool call has a blank id. */
    MISSING_TOOL_CALL_ID,

    /** A tool call has a blank tool name. */
    MISSING_TOOL_CALL_NAME,

    /** Two tool calls in one response share the same id. */
    DUPLICATE_TOOL_CALL_ID,

    /** A response carries more tool calls than the registry allows. */
    TOO_MANY_TOOL_CALLS,

    /** A tool handler returned a failure or threw an exception. */
    TOOL_HANDLER_FAILED,

    /** A tool definition was decoded from JSON and has no local handler bound. */
    TOOL_HANDLER_UNAVAILABLE,

    /** The orchestrator used all configured model iterations while tools were still requested. */
    ITERATION_LIMIT,

    /** The system prompt or the newest retained message cannot fit the token budget. */
    CONVERSATION_TOO_LARGE,

    /** Temperature is outside the supported `0.0..2.0` range. */
    INVALID_TEMPERATURE,

    /** Max output tokens is not positive. */
    INVALID_MAX_TOKENS,
}

/**
 * Failure raised by the AI runtime layer.
 *
 * This type intentionally does not extend the sealed `OnCraftError` hierarchy: that hierarchy is
 * closed to its own package. It flows through [org.oncraft.core.errors.Result.Failure] like every
 * other engine error and exposes a stable [code].
 */
class AiException(
    val code: AiErrorCode,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /** Stable textual form of [code], convenient for logs. */
    val stableCode: String get() = code.name
}

internal fun aiFailure(
    code: AiErrorCode,
    message: String,
    cause: Throwable? = null,
): org.oncraft.core.errors.Result.Failure =
    org.oncraft.core.errors.Result.Failure(AiException(code, message, cause))
