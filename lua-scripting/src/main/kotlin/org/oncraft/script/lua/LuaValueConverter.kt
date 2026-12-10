package org.oncraft.script.lua

import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Converts between [ScriptValue] and Lua values.
 *
 * Only nil, booleans, numbers, strings and tables are accepted. Functions, userdata and threads
 * are rejected with [LuaScriptErrorCode.INVALID_RESULT]. Tables with contiguous integer keys
 * `1..n` become [ScriptValue.ListValue]; all other tables become [ScriptValue.MapValue] with
 * string keys. Map exports are sorted by key.
 */
internal object LuaValueConverter {
    private const val MAX_DEPTH: Int = 32

    fun toLuaArguments(arguments: List<ScriptValue>, config: LuaScriptConfig): List<LuaValue> {
        if (arguments.size > config.maxResultEntries) {
            throw LuaScriptException(
                LuaScriptErrorCode.LIMIT_EXCEEDED,
                "argument list exceeds maxResultEntries=${config.maxResultEntries}",
            )
        }
        val budget = ConversionBudget(config.maxResultEntries)
        return arguments.map {
            toLua(it, config, budget, 0, LuaScriptErrorCode.INVALID_ARGUMENT)
        }
    }

    fun toLua(
        value: ScriptValue,
        config: LuaScriptConfig,
        code: LuaScriptErrorCode = LuaScriptErrorCode.INVALID_ARGUMENT,
    ): LuaValue = toLua(value, config, ConversionBudget(config.maxResultEntries), 0, code)

    private fun toLua(
        value: ScriptValue,
        config: LuaScriptConfig,
        budget: ConversionBudget,
        depth: Int,
        code: LuaScriptErrorCode,
    ): LuaValue {
        if (depth > MAX_DEPTH) {
            throw LuaScriptException(
                code,
                "value nesting exceeds $MAX_DEPTH levels",
            )
        }
        budget.consume(config)

        return when (value) {
            ScriptValue.Nil -> LuaValue.NIL
            is ScriptValue.Bool -> LuaValue.valueOf(value.value)
            is ScriptValue.Integer -> {
                if (value.value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
                    LuaValue.valueOf(value.value.toInt())
                } else {
                    LuaValue.valueOf(value.value.toDouble())
                }
            }
            is ScriptValue.Decimal -> {
                if (!value.value.isFinite()) {
                    throw LuaScriptException(code, "decimal values must be finite")
                }
                LuaValue.valueOf(value.value)
            }
            is ScriptValue.Text -> {
                requireStringLength(value.value, config, code)
                LuaValue.valueOf(value.value)
            }
            is ScriptValue.ListValue -> {
                if (value.values.size > config.maxResultEntries) {
                    throw LuaScriptException(
                        code,
                        "list exceeds maxResultEntries=${config.maxResultEntries}",
                    )
                }
                val table = LuaTable()
                value.values.forEachIndexed { index, item ->
                    table.set(index + 1, toLua(item, config, budget, depth + 1, code))
                }
                table
            }
            is ScriptValue.MapValue -> {
                if (value.values.size > config.maxResultEntries) {
                    throw LuaScriptException(
                        code,
                        "map exceeds maxResultEntries=${config.maxResultEntries}",
                    )
                }
                val table = LuaTable()
                value.values.toSortedMap().forEach { (key, item) ->
                    requireStringLength(key, config, code)
                    table.set(key, toLua(item, config, budget, depth + 1, code))
                }
                table
            }
        }
    }

    fun fromLuaResult(result: Varargs, config: LuaScriptConfig): ScriptValue {
        val count = result.narg()
        if (count == 0) return ScriptValue.Nil
        if (count > config.maxResultEntries) {
            throw LuaScriptException(
                LuaScriptErrorCode.LIMIT_EXCEEDED,
                "result has $count values, maxResultEntries=${config.maxResultEntries}",
            )
        }
        val budget = ConversionBudget(config.maxResultEntries)
        val seen = identitySet()
        if (count == 1) {
            return fromLua(result.arg(1), config, budget, 0, seen)
        }
        return ScriptValue.ListValue(
            (1..count).map { index ->
                fromLua(result.arg(index), config, budget, 0, seen)
            },
        )
    }

    private fun fromLua(
        value: LuaValue,
        config: LuaScriptConfig,
        budget: ConversionBudget,
        depth: Int,
        seen: MutableSet<LuaTable>,
    ): ScriptValue {
        if (depth > MAX_DEPTH) {
            throw LuaScriptException(
                LuaScriptErrorCode.LIMIT_EXCEEDED,
                "result nesting exceeds $MAX_DEPTH levels",
            )
        }
        budget.consume(config)

        return when {
            value.isnil() -> ScriptValue.Nil
            value.isboolean() -> ScriptValue.Bool(value.toboolean())
            value.isnumber() -> {
                val number = value.todouble()
                if (!number.isFinite()) {
                    throw LuaScriptException(
                        LuaScriptErrorCode.INVALID_RESULT,
                        "result contains a non-finite number",
                    )
                }
                if (value.isint()) {
                    ScriptValue.Integer(value.tolong())
                } else {
                    ScriptValue.Decimal(number)
                }
            }
            value.type() == LuaValue.TSTRING -> {
                val text = value.tojstring()
                requireStringLength(text, config, LuaScriptErrorCode.LIMIT_EXCEEDED)
                ScriptValue.Text(text)
            }
            value.istable() -> fromLuaTable(value.checktable(), config, budget, depth, seen)
            else -> throw LuaScriptException(
                LuaScriptErrorCode.INVALID_RESULT,
                "unsupported result type: ${value.typename()}",
            )
        }
    }

    private fun fromLuaTable(
        table: LuaTable,
        config: LuaScriptConfig,
        budget: ConversionBudget,
        depth: Int,
        seen: MutableSet<LuaTable>,
    ): ScriptValue {
        if (depth > MAX_DEPTH) {
            throw LuaScriptException(
                LuaScriptErrorCode.LIMIT_EXCEEDED,
                "result nesting exceeds $MAX_DEPTH levels",
            )
        }
        if (!seen.add(table)) {
            throw LuaScriptException(
                LuaScriptErrorCode.INVALID_RESULT,
                "result contains a cyclic table",
            )
        }
        try {
            val entries = ArrayList<Pair<LuaValue, LuaValue>>()
            var key = LuaValue.NIL
            while (true) {
                val next = table.next(key)
                key = next.arg1()
                if (key.isnil()) break
                entries += key to next.arg(2)
                if (entries.size > config.maxResultEntries) {
                    throw LuaScriptException(
                        LuaScriptErrorCode.LIMIT_EXCEEDED,
                        "table exceeds maxResultEntries=${config.maxResultEntries}",
                    )
                }
            }

            if (entries.isNotEmpty() && entries.all { it.first.isint() && it.first.toint() >= 1 }) {
                val maxIndex = entries.maxOf { it.first.toint() }
                if (maxIndex == entries.size) {
                    val array = arrayOfNulls<ScriptValue>(entries.size)
                    entries.forEach { (entryKey, entryValue) ->
                        array[entryKey.toint() - 1] =
                            fromLua(entryValue, config, budget, depth + 1, seen)
                    }
                    return ScriptValue.ListValue(
                        array.map { it ?: ScriptValue.Nil },
                    )
                }
            }

            val map = sortedMapOf<String, ScriptValue>()
            entries.forEach { (entryKey, entryValue) ->
                val keyText = when {
                    entryKey.type() == LuaValue.TSTRING -> entryKey.tojstring()
                    entryKey.isnumber() -> entryKey.tojstring()
                    else -> throw LuaScriptException(
                        LuaScriptErrorCode.INVALID_RESULT,
                        "map key must be a string or number, got ${entryKey.typename()}",
                    )
                }
                requireStringLength(keyText, config, LuaScriptErrorCode.LIMIT_EXCEEDED)
                val converted = fromLua(entryValue, config, budget, depth + 1, seen)
                if (map.put(keyText, converted) != null) {
                    throw LuaScriptException(
                        LuaScriptErrorCode.INVALID_RESULT,
                        "map contains duplicate key '$keyText'",
                    )
                }
            }
            return ScriptValue.MapValue(map)
        } finally {
            seen.remove(table)
        }
    }

    private fun requireStringLength(
        value: String,
        config: LuaScriptConfig,
        code: LuaScriptErrorCode,
    ) {
        if (value.length > config.maxStringLength) {
            throw LuaScriptException(
                code,
                "string length ${value.length} exceeds maxStringLength=${config.maxStringLength}",
            )
        }
    }

    private fun identitySet(): MutableSet<LuaTable> =
        Collections.newSetFromMap(IdentityHashMap<LuaTable, Boolean>())

    private class ConversionBudget(private val max: Int) {
        private var used: Int = 0

        fun consume(config: LuaScriptConfig) {
            used++
            if (used > max) {
                throw LuaScriptException(
                    LuaScriptErrorCode.LIMIT_EXCEEDED,
                    "value exceeds maxResultEntries=${config.maxResultEntries}",
                )
            }
        }
    }
}
