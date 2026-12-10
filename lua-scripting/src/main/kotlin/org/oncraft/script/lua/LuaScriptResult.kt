package org.oncraft.script.lua

/**
 * Result of one successful script invocation.
 *
 * [commands] is the deterministic, submission-ordered queue drained by the runtime. The same
 * commands were also handed to [ScriptHost.submit]. [logs] is an immutable copy of captured
 * `print` output. [instructionsExecuted] is the number of Lua bytecode instructions consumed.
 */
data class LuaScriptResult(
    val value: ScriptValue,
    val logs: List<String>,
    val commands: List<ScriptCommand>,
    val instructionsExecuted: Int,
)
