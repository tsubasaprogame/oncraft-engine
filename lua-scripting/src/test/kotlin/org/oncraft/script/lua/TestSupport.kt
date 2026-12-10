package org.oncraft.script.lua

import org.oncraft.core.errors.Result
import kotlin.test.assertEquals
import kotlin.test.fail

internal class RecordingHost(
    private val currentTick: Long = 10L,
    private val state: Map<String, ScriptValue> = emptyMap(),
) : ScriptHost {
    val submitted: MutableList<ScriptCommand> = mutableListOf()
    var tickCalls: Int = 0
        private set
    var snapshotCalls: Int = 0
        private set

    override fun tick(): Long {
        tickCalls++
        return currentTick
    }

    override fun snapshot(): Map<String, ScriptValue> {
        snapshotCalls++
        return state
    }

    override fun submit(command: ScriptCommand) {
        submitted += command
    }
}

internal fun runtime(
    config: LuaScriptConfig = LuaScriptConfig(),
    seed: Long = 0L,
): LuaScriptRuntime = LuaScriptRuntime(config, seed)

internal fun script(
    source: String,
    name: String = "test",
    config: LuaScriptConfig = LuaScriptConfig(),
    seed: Long = 0L,
): LuaScript = runtime(config, seed).loadOrThrow(name, source)

internal fun <T> assertFailureCode(
    expected: LuaScriptErrorCode,
    result: Result<T>,
): LuaScriptException {
    val failure = result as? Result.Failure
        ?: fail("expected failure $expected, got success ${result.getOrNull()}")
    val error = failure.error as? LuaScriptException
        ?: fail("expected LuaScriptException, got ${failure.error}")
    assertEquals(expected, error.code, "unexpected error code; message=${error.message}")
    return error
}
