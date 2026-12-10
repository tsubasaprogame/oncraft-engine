package org.oncraft.script.lua

/**
 * Limits and allowlists for one sandbox.
 *
 * There is deliberately no per-script memory limit: LuaJ does not expose a heap budget and the
 * JVM heap is process-wide. Memory is bounded indirectly by the instruction, string, log, result
 * and command limits. See `docs/LUA-SCRIPTING.md` for the full limitation list.
 */
class LuaScriptConfig(
    /** Maximum Lua bytecode instructions per call, including the top-level chunk. */
    val maxInstructions: Int = DEFAULT_MAX_INSTRUCTIONS,
    /** Maximum captured `print` lines per call. */
    val maxLogLines: Int = DEFAULT_MAX_LOG_LINES,
    /** Maximum length of any string entering or leaving the sandbox. */
    val maxStringLength: Int = DEFAULT_MAX_STRING_LENGTH,
    /** Maximum source length accepted by [LuaScriptRuntime.load]. */
    val maxSourceLength: Int = DEFAULT_MAX_SOURCE_LENGTH,
    /** Maximum number of values in a converted result or argument tree. */
    val maxResultEntries: Int = DEFAULT_MAX_RESULT_ENTRIES,
    /** Maximum number of payload entries in one command. */
    val maxCommandPayloadEntries: Int = DEFAULT_MAX_COMMAND_PAYLOAD_ENTRIES,
    /** Maximum number of queued commands per call. */
    val maxCommandsPerCall: Int = DEFAULT_MAX_COMMANDS_PER_CALL,
    /** Command types a script may submit. Empty means scripts cannot submit commands. */
    allowCommands: Set<String> = emptySet(),
) {
    val allowCommands: Set<String> = allowCommands.toSet()

    init {
        requirePositive(maxInstructions, "maxInstructions")
        requirePositive(maxLogLines, "maxLogLines")
        requirePositive(maxStringLength, "maxStringLength")
        requirePositive(maxSourceLength, "maxSourceLength")
        requirePositive(maxResultEntries, "maxResultEntries")
        requirePositive(maxCommandPayloadEntries, "maxCommandPayloadEntries")
        requirePositive(maxCommandsPerCall, "maxCommandsPerCall")
        this.allowCommands.forEach { command ->
            if (command.isBlank()) {
                throw LuaScriptException(
                    LuaScriptErrorCode.CONFIG_INVALID,
                    "allowCommands must not contain blank command types",
                )
            }
            if (command.length > maxStringLength) {
                throw LuaScriptException(
                    LuaScriptErrorCode.CONFIG_INVALID,
                    "allowCommands entry exceeds maxStringLength=$maxStringLength",
                )
            }
        }
    }

    private fun requirePositive(value: Int, name: String) {
        if (value < 1) {
            throw LuaScriptException(
                LuaScriptErrorCode.CONFIG_INVALID,
                "$name must be >= 1, got $value",
            )
        }
    }

    companion object {
        const val DEFAULT_MAX_INSTRUCTIONS: Int = 100_000
        const val DEFAULT_MAX_LOG_LINES: Int = 64
        const val DEFAULT_MAX_STRING_LENGTH: Int = 4_096
        const val DEFAULT_MAX_SOURCE_LENGTH: Int = 256 * 1024
        const val DEFAULT_MAX_RESULT_ENTRIES: Int = 1_024
        const val DEFAULT_MAX_COMMAND_PAYLOAD_ENTRIES: Int = 32
        const val DEFAULT_MAX_COMMANDS_PER_CALL: Int = 256
    }
}
