package org.oncraft.formula

/**
 * Represents the result of a formula evaluation.
 */
sealed interface Value {
    val isTruthy: Boolean
        get() = when (this) {
            is Value.Bool -> value
            is Value.Number -> value != 0.0
            is Value.Str -> value.isNotEmpty()
            Value.Null -> false
        }

    fun toAny(): Any = when (this) {
        is Value.Number -> value
        is Value.Str -> value
        is Value.Bool -> value
        Value.Null -> ""
    }

    data class Number(val value: Double) : Value
    data class Str(val value: String) : Value
    data class Bool(val value: Boolean) : Value
    object Null : Value
}
