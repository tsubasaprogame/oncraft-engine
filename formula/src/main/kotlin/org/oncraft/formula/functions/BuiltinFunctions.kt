package org.oncraft.formula.functions

import org.oncraft.formula.FormulaContext
import org.oncraft.formula.FormulaException
import org.oncraft.formula.Value
import org.oncraft.formula.Value.Str
import kotlin.math.abs
import kotlin.random.Random

/**
 * Built-in functions for formula evaluation.
 */
object BuiltinFunctions {

    private const val MIN_ARITY = 0
    private const val MAX_ARITY = 2

    fun min(args: List<Value>): Value {
        requireArity(args, 2, 2)
        val nums = args.map { toNumber(it, "min") }
        return Value.Number(nums.minOrNull() ?: Double.NaN)
    }

    fun max(args: List<Value>): Value {
        requireArity(args, 2, 2)
        val nums = args.map { toNumber(it, "max") }
        return Value.Number(nums.maxOrNull() ?: Double.NaN)
    }

    fun abs(args: List<Value>): Value {
        requireArity(args, 1, 1)
        val num = toNumber(args[0], "abs")
        return Value.Number(abs(num))
    }

    fun random(args: List<Value>, random: Random): Value {
        requireArity(args, 2, 2)
        val minVal = toNumber(args[0], "random min")
        val maxVal = toNumber(args[1], "random max")
        if (minVal > maxVal) throw FormulaException("random: min ($minVal) > max ($maxVal)")
        val value = random.nextInt(minVal.toInt(), maxVal.toInt() + 1).toDouble()
        return Value.Number(value)
    }

    fun has(args: List<Value>, context: FormulaContext): Value {
        requireArity(args, 1, 1)
        val name = when (val v = args[0]) {
            is Str -> v.value
            else -> throw FormulaException("has() requires a string argument")
        }
        return Value.Bool(context.hasParameter(name))
    }

    private fun requireArity(args: List<Value>, min: Int, max: Int) {
        if (args.size < min || args.size > max) {
            throw FormulaException("Function expects $min-$max arguments, got ${args.size}")
        }
    }

    private fun toNumber(value: Value, context: String): Double {
        if (value !is Value.Number) throw FormulaException("$context requires Number, got ${value::class.simpleName}")
        return value.value
    }
}
