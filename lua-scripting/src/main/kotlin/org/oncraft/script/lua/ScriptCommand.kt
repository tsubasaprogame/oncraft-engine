package org.oncraft.script.lua

/**
 * A validated command submitted by a script.
 *
 * Scripts can only submit commands. The caller drains [LuaScriptResult.commands] (and optionally
 * receives them through [ScriptHost.submit]) and remains responsible for applying them to the
 * engine. Nothing in this type mutates engine state.
 */
data class ScriptCommand(
    val type: String,
    val payload: Map<String, String> = emptyMap(),
) {
    init {
        if (type.isBlank()) {
            throw LuaScriptException(
                LuaScriptErrorCode.COMMAND_INVALID,
                "command type must not be blank",
            )
        }
        if (payload.keys.any { it.isBlank() }) {
            throw LuaScriptException(
                LuaScriptErrorCode.COMMAND_INVALID,
                "command payload keys must not be blank",
            )
        }
    }
}
