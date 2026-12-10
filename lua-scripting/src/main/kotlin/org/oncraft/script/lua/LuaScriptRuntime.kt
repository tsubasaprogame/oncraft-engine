package org.oncraft.script.lua

import org.luaj.vm2.Globals
import org.luaj.vm2.LuaError
import org.luaj.vm2.Prototype
import org.luaj.vm2.compiler.LuaC
import org.oncraft.core.errors.Result
import java.io.StringReader

/**
 * Compiles and runs sandboxed Lua scripts.
 *
 * Loading validates the source and compiles it to a LuaJ prototype. Every call creates a fresh
 * sandbox and executes the top-level chunk followed by the requested entry function, so one call
 * cannot observe globals from another. The host supplies the tick, a read-only snapshot and the
 * command sink; the runtime never mutates engine state.
 */
class LuaScriptRuntime(
    val config: LuaScriptConfig = LuaScriptConfig(),
    val seed: Long = 0L,
) {
    /**
     * Compiles [source] without running it.
     *
     * Fails with [LuaScriptErrorCode.SYNTAX] on a compile error,
     * [LuaScriptErrorCode.INVALID_ARGUMENT] for a blank/oversized name and
     * [LuaScriptErrorCode.LIMIT_EXCEEDED] for oversized source.
     */
    fun load(name: String, source: String): Result<LuaScript> {
        if (name.isBlank()) {
            return luaFailure(LuaScriptErrorCode.INVALID_ARGUMENT, "script name must not be blank")
        }
        if (name.length > config.maxStringLength) {
            return luaFailure(
                LuaScriptErrorCode.LIMIT_EXCEEDED,
                "script name exceeds maxStringLength=${config.maxStringLength}",
            )
        }
        if (name.any { it == '\n' || it == '\r' }) {
            return luaFailure(
                LuaScriptErrorCode.INVALID_ARGUMENT,
                "script name must not contain line breaks",
            )
        }
        if (source.length > config.maxSourceLength) {
            return luaFailure(
                LuaScriptErrorCode.LIMIT_EXCEEDED,
                "script source length ${source.length} exceeds " +
                    "maxSourceLength=${config.maxSourceLength}",
            )
        }

        return try {
            val compilerGlobals = Globals()
            LuaC.install(compilerGlobals)
            val prototype = compilerGlobals.compilePrototype(StringReader(source), "@$name")
            Result.Success(LuaScript(name, config, seed, prototype))
        } catch (error: LuaError) {
            luaFailure(
                LuaScriptErrorCode.SYNTAX,
                "script '$name' does not compile: ${sanitizeLuaMessage(error, name)}",
                error,
            )
        } catch (t: Throwable) {
            luaFailure(
                LuaScriptErrorCode.SYNTAX,
                "script '$name' does not compile",
                t,
            )
        }
    }

    /** Convenience wrapper that throws instead of returning [Result.Failure]. */
    fun loadOrThrow(name: String, source: String): LuaScript = load(name, source).getOrThrow()
}

/**
 * A compiled script. Instances are immutable and safe to reuse; calls are isolated from each other.
 */
class LuaScript internal constructor(
    val name: String,
    private val config: LuaScriptConfig,
    private val seed: Long,
    private val prototype: Prototype,
) {
    /**
     * Runs the top-level chunk and then [functionName] with [arguments] against a fresh sandbox.
     *
     * The returned [LuaScriptResult.commands] are already drained and also delivered to
     * [ScriptHost.submit] in submission order. Commands are delivered only when the script and
     * result conversion succeed.
     */
    fun call(
        functionName: String,
        arguments: List<ScriptValue> = emptyList(),
        host: ScriptHost,
    ): Result<LuaScriptResult> {
        if (functionName.isBlank()) {
            return luaFailure(
                LuaScriptErrorCode.INVALID_ARGUMENT,
                "function name must not be blank",
            )
        }
        if (functionName.length > config.maxStringLength) {
            return luaFailure(
                LuaScriptErrorCode.LIMIT_EXCEEDED,
                "function name exceeds maxStringLength=${config.maxStringLength}",
            )
        }

        return try {
            val sandbox = LuaSandbox(config, seed, host, name)
            Result.Success(sandbox.execute(prototype, functionName, arguments))
        } catch (error: LuaScriptException) {
            Result.Failure(error)
        } catch (t: Throwable) {
            Result.Failure(
                LuaScriptException(
                    LuaScriptErrorCode.RUNTIME,
                    "script '$name' failed",
                    t,
                ),
            )
        }
    }

    /** Convenience wrapper that throws instead of returning [Result.Failure]. */
    fun callOrThrow(
        functionName: String,
        arguments: List<ScriptValue> = emptyList(),
        host: ScriptHost,
    ): LuaScriptResult = call(functionName, arguments, host).getOrThrow()
}
