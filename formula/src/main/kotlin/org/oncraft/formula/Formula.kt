package org.oncraft.formula

import org.oncraft.formula.expression.Expression
import org.oncraft.formula.parser.FormulaLexer
import org.oncraft.formula.parser.FormulaParser
import org.oncraft.formula.evaluator.FormulaEvaluator
import kotlin.random.Random

/**
 * Main facade for formula parsing and evaluation.
 *
 * Usage:
 *   val value = Formula.evaluate("hp > 0 && ammo >= 10", context)
 */
object Formula {

    fun parse(input: String): Expression {
        val tokens = FormulaLexer.tokenize(input)
        return FormulaParser(tokens).parse()
    }

    fun evaluate(input: String, context: FormulaContext, random: Random = Random.Default): Value {
        val expr = parse(input)
        return FormulaEvaluator.evaluate(expr, context, random)
    }

    fun evaluate(expr: Expression, context: FormulaContext, random: Random = Random.Default): Value {
        return FormulaEvaluator.evaluate(expr, context, random)
    }
}
