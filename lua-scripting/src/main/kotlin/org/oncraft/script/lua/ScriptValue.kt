package org.oncraft.script.lua

/**
 * Typed value model shared by scripts and the host.
 *
 * The model intentionally contains only primitives, lists and string-keyed maps. Lua functions,
 * userdata, threads and arbitrary Java objects never cross the host boundary. [ListValue] is an
 * ordered array (Lua indices `1..n`), while [MapValue] is an unordered string-keyed map; map keys
 * are sorted whenever they are exported.
 */
sealed interface ScriptValue {
    /** Lua `nil`. */
    data object Nil : ScriptValue

    /** Lua boolean. */
    data class Bool(val value: Boolean) : ScriptValue

    /** An integral number. Values outside the 32-bit range cross Lua as doubles. */
    data class Integer(val value: Long) : ScriptValue

    /** A non-integral / floating-point number. Must be finite. */
    data class Decimal(val value: Double) : ScriptValue

    /** A Lua string. */
    data class Text(val value: String) : ScriptValue

    /** An ordered Lua array. */
    data class ListValue(val values: List<ScriptValue>) : ScriptValue

    /** A string-keyed Lua table. Key order is not significant. */
    data class MapValue(val values: Map<String, ScriptValue>) : ScriptValue

    companion object {
        /**
         * Converts common Kotlin primitives, lists and maps.
         *
         * Throws [LuaScriptException] with [LuaScriptErrorCode.INVALID_ARGUMENT] for unsupported
         * types, non-string map keys and non-finite floating-point values.
         */
        fun of(value: Any?): ScriptValue = when (value) {
            null -> Nil
            is ScriptValue -> value
            is Boolean -> Bool(value)
            is Byte -> Integer(value.toLong())
            is Short -> Integer(value.toLong())
            is Int -> Integer(value.toLong())
            is Long -> Integer(value)
            is Float -> {
                requireFinite(value.toDouble(), "Float")
                Decimal(value.toDouble())
            }
            is Double -> {
                requireFinite(value, "Double")
                Decimal(value)
            }
            is String -> Text(value)
            is List<*> -> ListValue(value.map(::of))
            is Map<*, *> -> MapValue(
                value.entries
                    .associate { (key, item) ->
                        val name = key as? String
                            ?: throw LuaScriptException(
                                LuaScriptErrorCode.INVALID_ARGUMENT,
                                "script map keys must be strings",
                            )
                        name to of(item)
                    }
                    .toSortedMap(),
            )
            else -> throw LuaScriptException(
                LuaScriptErrorCode.INVALID_ARGUMENT,
                "unsupported script value type: ${value::class.simpleName}",
            )
        }

        private fun requireFinite(value: Double, kind: String) {
            if (!value.isFinite()) {
                throw LuaScriptException(
                    LuaScriptErrorCode.INVALID_ARGUMENT,
                    "$kind values must be finite",
                )
            }
        }
    }
}
