package org.oncraft.formula.evaluator

import org.oncraft.formula.FormulaContext
import org.oncraft.formula.FormulaException
import org.oncraft.formula.expression.Expression
import org.oncraft.formula.functions.BuiltinFunctions
import org.oncraft.formula.Value
import kotlin.random.Random

/**
 * Evaluates an AST (Expression) against a FormulaContext with optional seeded Random.
 */
object FormulaEvaluator {

    fun evaluate(expr: Expression, context: FormulaContext, random: Random = Random.Default): Value {
        return when (expr) {
            is Expression.NumberLiteral -> Value.Number(expr.value)
            is Expression.StringLiteral -> Value.Str(expr.value)
            is Expression.BooleanLiteral -> Value.Bool(expr.value)
            is Expression.VariableRef -> evaluateVariable(expr, context)
            is Expression.UnaryOp -> evaluateUnary(expr, context, random)
            is Expression.BinaryOp -> evaluateBinary(expr, context, random)
            is Expression.FunctionCall -> evaluateFunction(expr, context, random)
        }
    }

    private fun evaluateVariable(expr: Expression.VariableRef, context: FormulaContext): Value {
        context.getParameter(expr.name)?.let { return it }
        throw FormulaException("Unknown variable: '${expr.name}'")
    }

    private fun evaluateUnary(expr: Expression.UnaryOp, context: FormulaContext, random: Random): Value {
        val operand = evaluate(expr.operand, context, random)
        return when (expr.op) {
            "-" -> {
                if (operand !is Value.Number) throw FormulaException("Unary - requires Number, got ${operand::class.simpleName}")
                Value.Number(-operand.value)
            }
            "!" -> {
                if (operand !is Value.Bool) throw FormulaException("Unary ! requires Bool, got ${operand::class.simpleName}")
                Value.Bool(!operand.value)
            }
            else -> throw FormulaException("Unknown unary operator: '${expr.op}'")
        }
    }

    private fun evaluateBinary(expr: Expression.BinaryOp, context: FormulaContext, random: Random): Value {
        return when (expr.op) {
            "||" -> {
                // Strict Bool with short-circuit: evaluate left first, skip right if true
                val l = evaluate(expr.left, context, random)
                if (l !is Value.Bool) throw FormulaException("|| requires Bool operands, got ${l::class.simpleName}")
                if (l.value) return Value.Bool(true)  // short-circuit: right NOT evaluated
                val r = evaluate(expr.right, context, random)
                if (r !is Value.Bool) throw FormulaException("|| requires Bool operands, got ${r::class.simpleName}")
                return Value.Bool(r.value)
            }
            "&&" -> {
                // Strict Bool with short-circuit: evaluate left first, skip right if false
                val l = evaluate(expr.left, context, random)
                if (l !is Value.Bool) throw FormulaException("&& requires Bool operands, got ${l::class.simpleName}")
                if (!l.value) return Value.Bool(false)  // short-circuit: right NOT evaluated
                val r = evaluate(expr.right, context, random)
                if (r !is Value.Bool) throw FormulaException("&& requires Bool operands, got ${r::class.simpleName}")
                return Value.Bool(r.value)
            }
            "==", "!=" -> {
                val left = evaluate(expr.left, context, random)
                val right = evaluate(expr.right, context, random)
                evaluateEquality(left, right, expr.op)
            }
            "<", "<=", ">", ">=" -> {
                val left = evaluate(expr.left, context, random)
                val right = evaluate(expr.right, context, random)
                evaluateComparison(left, right, expr.op)
            }
            "+", "-", "*", "/", "%" -> {
                val left = evaluate(expr.left, context, random)
                val right = evaluate(expr.right, context, random)
                evaluateArithmetic(left, right, expr.op)
            }
            else -> throw FormulaException("Unknown binary operator: '${expr.op}'")
        }
    }

    private fun evaluateEquality(l: Value, r: Value, op: String): Value {
        if (l::class != r::class) throw FormulaException("Cannot compare ${l::class.simpleName} with ${r::class.simpleName}")
        val result = when {
            l is Value.Number && r is Value.Number -> l.value == r.value
            l is Value.Str && r is Value.Str -> l.value == r.value
            l is Value.Bool && r is Value.Bool -> l.value == r.value
            else -> throw FormulaException("Cannot compare ${l::class.simpleName} with ${r::class.simpleName}")
        }
        return Value.Bool(if (op == "==") result else !result)
    }

    private fun evaluateComparison(l: Value, r: Value, op: String): Value {
        if (l !is Value.Number || r !is Value.Number) {
            if (l is Value.Str && r is Value.Str) {
                // String comparison
            } else {
                throw FormulaException("Comparison requires Number operands, got ${l::class.simpleName} and ${r::class.simpleName}")
            }
        }
        val result = when {
            l is Value.Number && r is Value.Number -> when (op) {
                "<" -> l.value < r.value
                "<=" -> l.value <= r.value
                ">" -> l.value > r.value
                ">=" -> l.value >= r.value
                else -> false
            }
            l is Value.Str && r is Value.Str -> when (op) {
                "<" -> l.value < r.value
                "<=" -> l.value <= r.value
                ">" -> l.value > r.value
                ">=" -> l.value >= r.value
                else -> false
            }
            else -> throw FormulaException("Comparison requires Number or String operands")
        }
        return Value.Bool(result)
    }

    private fun evaluateArithmetic(l: Value, r: Value, op: String): Value {
        return when {
            l is Value.Number && r is Value.Number -> {
                val result = when (op) {
                    "+" -> l.value + r.value
                    "-" -> l.value - r.value
                    "*" -> l.value * r.value
                    "/" -> if (r.value == 0.0) throw FormulaException("Division by zero") else l.value / r.value
                    "%" -> if (r.value == 0.0) throw FormulaException("Modulo by zero") else l.value % r.value
                    else -> throw FormulaException("Unknown operator: '$op'")
                }
                Value.Number(result)
            }
            l is Value.Str && r is Value.Str && op == "+" -> Value.Str(l.value + r.value)
            else -> throw FormulaException("Operator '$op' cannot be applied to ${l::class.simpleName} and ${r::class.simpleName}")
        }
    }

    private fun evaluateFunction(
        expr: Expression.FunctionCall,
        context: FormulaContext,
        random: Random
    ): Value {
        val evaluatedArgs = expr.args.map { evaluate(it, context, random) }
        return when (expr.name.lowercase()) {
            "min" -> BuiltinFunctions.min(evaluatedArgs)
            "max" -> BuiltinFunctions.max(evaluatedArgs)
            "abs" -> BuiltinFunctions.abs(evaluatedArgs)
            "random" -> BuiltinFunctions.random(evaluatedArgs, random)
            "has" -> BuiltinFunctions.has(evaluatedArgs, context)
            else -> throw FormulaException("Unknown function: '${expr.name}'")
        }
    }
}
