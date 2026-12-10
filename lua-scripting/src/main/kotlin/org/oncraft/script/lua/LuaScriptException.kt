package org.oncraft.script.lua

import org.oncraft.core.errors.Result

/**
 * Stable, machine-readable failure codes for the sandboxed Lua layer.
 *
 * Enum names are part of the public contract. Human-readable exception messages are diagnostic
 * and must not be parsed.
 */
enum class LuaScriptErrorCode {
    /** The supplied [LuaScriptConfig] is structurally invalid. */
    CONFIG_INVALID,

    /** The script source could not be compiled. */
    SYNTAX,

    /** The script failed while running. */
    RUNTIME,

    /** The instruction budget for one invocation was exhausted. */
    BUDGET,

    /** The script tried to read a global that the sandbox does not expose. */
    FORBIDDEN_GLOBAL,

    /** A host call or reply carried a value of the wrong shape. */
    INVALID_ARGUMENT,

    /** The script returned a value that cannot cross the host boundary. */
    INVALID_RESULT,

    /** The requested entry function is not defined by the script. */
    FUNCTION_NOT_FOUND,

    /** A [ScriptCommand] is structurally invalid. */
    COMMAND_INVALID,

    /** The command type is not in the configured allowlist. */
    COMMAND_NOT_ALLOWED,

    /** A log line, string, payload, value or queue exceeded a configured limit. */
    LIMIT_EXCEEDED,

    /** The caller-provided [ScriptHost] failed. */
    HOST_FAILED,
}

/**
 * Failure raised by the sandboxed Lua layer.
 *
 * This type deliberately does not extend the sealed `OnCraftError` hierarchy (closed to its own
 * package). It flows through [org.oncraft.core.errors.Result.Failure] like every other engine error
 * and exposes a stable [code].
 */
class LuaScriptException(
    val code: LuaScriptErrorCode,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /** Stable textual form of [code], convenient for logs. */
    val stableCode: String get() = code.name
}

internal fun luaFailure(
    code: LuaScriptErrorCode,
    message: String,
    cause: Throwable? = null,
): Result.Failure = Result.Failure(LuaScriptException(code, message, cause))
