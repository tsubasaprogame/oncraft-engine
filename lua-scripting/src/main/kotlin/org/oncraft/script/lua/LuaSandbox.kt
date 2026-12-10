package org.oncraft.script.lua

import org.luaj.vm2.Globals
import org.luaj.vm2.LuaClosure
import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaString
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Prototype
import org.luaj.vm2.Varargs
import org.luaj.vm2.compiler.LuaC
import org.luaj.vm2.lib.BaseLib
import org.luaj.vm2.lib.MathLib
import org.luaj.vm2.lib.OneArgFunction
import org.luaj.vm2.lib.PackageLib
import org.luaj.vm2.lib.StringLib
import org.luaj.vm2.lib.TableLib
import org.luaj.vm2.lib.VarArgFunction
import org.luaj.vm2.lib.ZeroArgFunction

/**
 * One fresh Lua environment for exactly one script invocation.
 *
 * A new sandbox is created per call. Script globals therefore never leak between calls; durable
 * state belongs to the host, not to Lua. The environment exposes `base` (without file/load/os
 * hooks), `math` (with a deterministic `random`), `string`, `table`, `utf8` and the `host` table.
 */
internal class LuaSandbox(
    private val config: LuaScriptConfig,
    private val seed: Long,
    private val host: ScriptHost,
    private val scriptName: String,
) {
    private val globals = Globals()
    private val budget = BudgetDebugLib(config.maxInstructions)
    private val logs = ArrayList<String>()
    private val commands = ArrayList<ScriptCommand>()
    private val initialRngSeed: Long
    private val rng: DeterministicRandom

    init {
        val tick = try {
            host.tick()
        } catch (t: Throwable) {
            throw LuaScriptException(
                LuaScriptErrorCode.HOST_FAILED,
                "host tick failed before script '$scriptName'",
                t,
            )
        }
        initialRngSeed = DeterministicRandom.seedFor(seed, tick)
        rng = DeterministicRandom(initialRngSeed)
        installLibraries()
    }

    fun execute(
        prototype: Prototype,
        functionName: String,
        arguments: List<ScriptValue>,
    ): LuaScriptResult {
        val luaArguments = LuaValueConverter.toLuaArguments(arguments, config)

        try {
            LuaClosure(prototype, globals).invoke().eval()

            val function = globals.rawget(functionName)
            if (!function.isfunction()) {
                throw LuaScriptException(
                    LuaScriptErrorCode.FUNCTION_NOT_FOUND,
                    "script '$scriptName' does not define function '$functionName'",
                )
            }

            // eval() forces lazy tail calls to run inside this sandbox's error handling.
            val result = function.invoke(LuaValue.varargsOf(luaArguments.toTypedArray())).eval()
            val value = LuaValueConverter.fromLuaResult(result, config)

            commands.forEach { command ->
                try {
                    host.submit(command)
                } catch (t: Throwable) {
                    throw LuaScriptException(
                        LuaScriptErrorCode.HOST_FAILED,
                        "host rejected command '${command.type}'",
                        t,
                    )
                }
            }

            return LuaScriptResult(
                value = value,
                logs = logs.toList(),
                commands = commands.toList(),
                instructionsExecuted = budget.executed,
            )
        } catch (t: Throwable) {
            throw toScriptException(t)
        }
    }

    private fun toScriptException(error: Throwable): LuaScriptException {
        if (error is LuaScriptException) return error
        if (error is LuaError) return mapLuaError(error)
        markerToException(error, error)?.let { return it }
        return LuaScriptException(
            LuaScriptErrorCode.RUNTIME,
            "script '$scriptName' failed",
            error,
        )
    }

    private fun markerToException(
        cause: Throwable,
        error: Throwable?,
    ): LuaScriptException? = when (cause) {
        is ScriptBudgetExceeded -> LuaScriptException(
            LuaScriptErrorCode.BUDGET,
            cause.message ?: "instruction budget exceeded",
            error,
        )
        is ScriptForbiddenGlobal -> LuaScriptException(
            LuaScriptErrorCode.FORBIDDEN_GLOBAL,
            cause.message ?: "forbidden global",
            error,
        )
        is ScriptCommandDenied -> LuaScriptException(
            LuaScriptErrorCode.COMMAND_NOT_ALLOWED,
            cause.message ?: "command not allowed",
            error,
        )
        is ScriptInvalidArgument -> LuaScriptException(
            LuaScriptErrorCode.INVALID_ARGUMENT,
            cause.message ?: "invalid argument",
            error,
        )
        is ScriptLimitExceeded -> LuaScriptException(
            LuaScriptErrorCode.LIMIT_EXCEEDED,
            cause.message ?: "limit exceeded",
            error,
        )
        is ScriptHostFailed -> LuaScriptException(
            LuaScriptErrorCode.HOST_FAILED,
            cause.message ?: "host failed",
            error,
        )
        else -> null
    }

    private fun installLibraries() {
        globals.load(BaseLib())
        // PackageLib is needed only so TableLib/StringLib/MathLib can populate package.loaded.
        // The package table and require are removed before any script runs.
        globals.load(PackageLib())
        globals.load(TableLib())
        globals.load(StringLib())
        isolateStringMetatable()
        globals.load(MathLib())
        globals.load(Utf8Lib())
        globals.load(budget)
        LuaC.install(globals)

        removeForbiddenGlobals()
        removeStringDump()
        replacePrint()
        replaceTostring()
        replaceRandom()
        installHostTable()
        installForbiddenGlobalIndex()
    }

    /**
     * LuaJ keeps the primitive-string metatable in a static field that is initialized only once.
     * Point it at this sandbox's own `string` table so a script cannot poison string methods for a
     * later call. Calls are serialized (documented), and the next sandbox overwrites the static.
     */
    private fun isolateStringMetatable() {
        val stringLib = globals.rawget("string")
        if (stringLib.istable()) {
            LuaString.s_metatable = LuaValue.tableOf(arrayOf(LuaValue.INDEX, stringLib))
        }
    }

    private fun removeForbiddenGlobals() {
        FORBIDDEN_GLOBALS.forEach { name ->
            globals.rawset(name, LuaValue.NIL)
        }
    }

    private fun removeStringDump() {
        val stringLib = globals.rawget("string")
        if (stringLib.istable()) {
            stringLib.set("dump", LuaValue.NIL)
        }
    }

    private fun replacePrint() {
        globals.set(
            "print",
            object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    val line = (1..args.narg())
                        .joinToString("\t") { deterministicToString(args.arg(it)) }
                    if (line.length > config.maxStringLength) {
                        throw ScriptLimitExceeded(
                            "print line length ${line.length} exceeds " +
                                "maxStringLength=${config.maxStringLength}",
                        )
                    }
                    if (logs.size >= config.maxLogLines) {
                        throw ScriptLimitExceeded(
                            "print produced more than maxLogLines=${config.maxLogLines} lines",
                        )
                    }
                    logs += line
                    return LuaValue.NONE
                }
            },
        )
    }

    private fun replaceTostring() {
        globals.set(
            "tostring",
            object : OneArgFunction() {
                override fun call(arg: LuaValue): LuaValue =
                    LuaValue.valueOf(deterministicToString(arg))
            },
        )
    }

    private fun replaceRandom() {
        val math = globals.rawget("math")
        if (!math.istable()) return

        math.set(
            "random",
            object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    return when (args.narg()) {
                        0 -> LuaValue.valueOf(rng.nextDouble())
                        1 -> {
                            val upper = args.checkint(1)
                            if (upper < 1) LuaValue.error("interval is empty")
                            LuaValue.valueOf(1 + rng.nextInt(upper))
                        }
                        else -> {
                            val lower = args.checkint(1)
                            val upper = args.checkint(2)
                            if (upper < lower) LuaValue.error("interval is empty")
                            val span = upper.toLong() - lower.toLong() + 1
                            if (span > Int.MAX_VALUE.toLong()) {
                                LuaValue.error("interval is too large")
                            }
                            LuaValue.valueOf(lower + rng.nextInt(span.toInt()))
                        }
                    }
                }
            },
        )

        math.set(
            "randomseed",
            object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    if (args.narg() == 0) {
                        rng.reset(initialRngSeed)
                    } else {
                        val value = args.arg(1)
                        if (!value.isnumber()) {
                            throw ScriptInvalidArgument("math.randomseed expects a number")
                        }
                        rng.reset(value.tolong())
                    }
                    return LuaValue.NONE
                }
            },
        )
    }

    private fun installHostTable() {
        val hostTable = LuaTable()

        hostTable.set(
            "tick",
            object : ZeroArgFunction() {
                override fun call(): LuaValue {
                    return try {
                        luaNumber(host.tick())
                    } catch (t: Throwable) {
                        throw ScriptHostFailed("host tick failed", t)
                    }
                }
            },
        )

        hostTable.set(
            "snapshot",
            object : ZeroArgFunction() {
                override fun call(): LuaValue {
                    return try {
                        LuaValueConverter.toLua(
                            ScriptValue.MapValue(host.snapshot()),
                            config,
                            LuaScriptErrorCode.HOST_FAILED,
                        )
                    } catch (error: LuaScriptException) {
                        throw error
                    } catch (t: Throwable) {
                        throw ScriptHostFailed("host snapshot failed", t)
                    }
                }
            },
        )

        hostTable.set(
            "submit",
            object : VarArgFunction() {
                override fun invoke(args: Varargs): Varargs {
                    val typeValue = args.arg(1)
                    if (typeValue.type() != LuaValue.TSTRING) {
                        throw ScriptInvalidArgument("command type must be a string")
                    }
                    val type = typeValue.tojstring()
                    if (type.isBlank()) {
                        throw ScriptInvalidArgument("command type must not be blank")
                    }
                    if (type.length > config.maxStringLength) {
                        throw ScriptLimitExceeded(
                            "command type length exceeds maxStringLength=${config.maxStringLength}",
                        )
                    }
                    if (type !in config.allowCommands) {
                        throw ScriptCommandDenied(type)
                    }

                    val payload = readPayload(args.arg(2))
                    if (commands.size >= config.maxCommandsPerCall) {
                        throw ScriptLimitExceeded(
                            "more than maxCommandsPerCall=${config.maxCommandsPerCall} commands",
                        )
                    }
                    commands += ScriptCommand(type, payload)
                    return LuaValue.NONE
                }
            },
        )

        globals.set("host", hostTable)
    }

    private fun readPayload(value: LuaValue): Map<String, String> {
        if (value.isnil()) return emptyMap()
        if (!value.istable()) {
            throw ScriptInvalidArgument("command payload must be a table")
        }
        val table = value.checktable()
        val payload = sortedMapOf<String, String>()
        var key = LuaValue.NIL
        while (true) {
            val next = table.next(key)
            key = next.arg1()
            if (key.isnil()) break
            if (key.type() != LuaValue.TSTRING) {
                throw ScriptInvalidArgument("command payload keys must be strings")
            }
            val name = key.tojstring()
            if (name.length > config.maxStringLength) {
                throw ScriptLimitExceeded(
                    "command payload key length exceeds maxStringLength=${config.maxStringLength}",
                )
            }
            if (payload.size >= config.maxCommandPayloadEntries) {
                throw ScriptLimitExceeded(
                    "command payload has more than " +
                        "maxCommandPayloadEntries=${config.maxCommandPayloadEntries} entries",
                )
            }
            val entry = next.arg(2)
            if (entry.type() != LuaValue.TSTRING) {
                throw ScriptInvalidArgument("command payload values must be strings")
            }
            val text = entry.tojstring()
            if (text.length > config.maxStringLength) {
                throw ScriptLimitExceeded(
                    "command payload value length exceeds " +
                        "maxStringLength=${config.maxStringLength}",
                )
            }
            if (payload.put(name, text) != null) {
                throw ScriptInvalidArgument("duplicate command payload key '$name'")
            }
        }
        return payload
    }

    private fun installForbiddenGlobalIndex() {
        val index = object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs {
                val key = args.arg(2)
                if (key.isstring()) {
                    val name = key.tojstring()
                    if (name in FORBIDDEN_GLOBALS) {
                        throw ScriptForbiddenGlobal(name)
                    }
                }
                return LuaValue.NIL
            }
        }
        globals.setmetatable(LuaValue.tableOf(arrayOf(LuaValue.INDEX, index)))
    }

    private fun mapLuaError(error: LuaError): LuaScriptException {
        var cause: Throwable? = error.cause
        var depth = 0
        while (cause != null && depth++ < 8) {
            if (cause is LuaScriptException) return cause
            markerToException(cause, error)?.let { return it }
            cause = cause.cause
        }
        return LuaScriptException(
            LuaScriptErrorCode.RUNTIME,
            sanitizeLuaMessage(error, scriptName),
            error,
        )
    }

    private fun luaNumber(value: Long): LuaValue =
        if (value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
            LuaValue.valueOf(value.toInt())
        } else {
            LuaValue.valueOf(value.toDouble())
        }

    private companion object {
        val FORBIDDEN_GLOBALS: Set<String> = setOf(
            "os",
            "io",
            "package",
            "debug",
            "dofile",
            "loadfile",
            "load",
            "loadstring",
            "require",
            "collectgarbage",
            "module",
            "coroutine",
            "bit32",
            "luajava",
        )
    }
}

internal fun deterministicToString(value: LuaValue): String = when {
    value.isnil() -> "nil"
    value.isboolean() -> if (value.toboolean()) "true" else "false"
    value.isnumber() -> value.tojstring()
    value.isstring() -> value.tojstring()
    value.istable() -> "table"
    value.isfunction() -> "function"
    value.isthread() -> "thread"
    else -> "userdata"
}

internal fun sanitizeLuaMessage(error: LuaError, scriptName: String): String {
    val raw = error.message ?: "script error"
    val firstLine = raw.lineSequence().firstOrNull()?.trim().orEmpty()
    val cleaned = firstLine
        .removePrefix("vm error: ")
        .replace(Regex("\\s+"), " ")
    val safe = cleaned.ifBlank { "script error" }
    return safe.take(MAX_ERROR_MESSAGE_LENGTH).ifBlank { "script '$scriptName' failed" }
}

private const val MAX_ERROR_MESSAGE_LENGTH: Int = 512
