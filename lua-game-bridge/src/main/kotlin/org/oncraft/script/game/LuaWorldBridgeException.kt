package org.oncraft.script.game

import org.oncraft.core.errors.Result
import org.oncraft.script.lua.LuaScriptErrorCode
import org.oncraft.script.lua.LuaScriptException

/**
 * Stable failure codes for the Lua -> `NetworkWorld` bridge.
 *
 * Enum names are part of the public contract. Human-readable exception messages are diagnostic
 * and must not be parsed. [LuaWorldBridgeException.luaCode] preserves the underlying sandbox code
 * when the failure came from `:lua-scripting`.
 */
enum class LuaWorldErrorCode {
    /** A bridge configuration value is structurally invalid. */
    CONFIG_INVALID,

    /** The script source did not compile. */
    COMPILE_FAILED,

    /** The requested player id does not exist in the world or the runner. */
    UNKNOWN_PLAYER,

    /** The player exists in the world but is not controlled by this runner. */
    WRONG_PLAYER,

    /** The player already has a script call waiting for the next step. */
    PENDING_CALL,

    /** A script command type is outside the `thrust`/`turn`/`brake` allowlist. */
    UNKNOWN_COMMAND,

    /** A script command payload is not exactly `{ amount = "<finite number>" }`. */
    INVALID_COMMAND_PAYLOAD,

    /** The sandbox rejected a command before it reached the bridge. */
    COMMAND_REJECTED,

    /** The script failed for a reason that is not a sandbox budget or forbidden global. */
    SCRIPT_FAILED,

    /** The script exhausted `LuaScriptConfig.maxInstructions`. */
    SCRIPT_BUDGET,

    /** The script tried to read a sandbox-forbidden global such as `os` or `io`. */
    SCRIPT_FORBIDDEN,

    /** `NetworkWorld.applyCommands` rejected an already pending command. */
    APPLY_FAILED,

    /** `NetworkWorld.step` failed. */
    STEP_FAILED,
}

/**
 * Failure raised by the Lua -> world bridge.
 *
 * Like `LuaScriptException`, this type does not extend the sealed `OnCraftError` hierarchy, which
 * is closed to its own package. It flows through [Result.Failure] and exposes a stable [code].
 */
class LuaWorldBridgeException(
    val code: LuaWorldErrorCode,
    message: String,
    val luaCode: LuaScriptErrorCode? = null,
    cause: Throwable? = null,
) : Exception(message, cause) {

    /** Stable textual form of [code], convenient for logs. */
    val stableCode: String get() = code.name

    companion object {
        /** Wraps a sandbox failure into a bridge failure with a stable bridge code. */
        fun scriptFailure(playerId: String, error: Throwable): LuaWorldBridgeException {
            val lua = error as? LuaScriptException
            val code = when (lua?.code) {
                LuaScriptErrorCode.BUDGET -> LuaWorldErrorCode.SCRIPT_BUDGET
                LuaScriptErrorCode.FORBIDDEN_GLOBAL -> LuaWorldErrorCode.SCRIPT_FORBIDDEN
                LuaScriptErrorCode.COMMAND_NOT_ALLOWED,
                LuaScriptErrorCode.COMMAND_INVALID,
                -> LuaWorldErrorCode.COMMAND_REJECTED

                else -> LuaWorldErrorCode.SCRIPT_FAILED
            }
            return LuaWorldBridgeException(
                code = code,
                message = "script control for '$playerId' failed" +
                    (lua?.code?.let { " with $it" } ?: ""),
                luaCode = lua?.code,
                cause = error,
            )
        }
    }
}

internal fun bridgeFailure(
    code: LuaWorldErrorCode,
    message: String,
    cause: Throwable? = null,
    luaCode: LuaScriptErrorCode? = null,
): Result.Failure = Result.Failure(LuaWorldBridgeException(code, message, luaCode, cause))
