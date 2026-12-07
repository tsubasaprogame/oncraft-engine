package org.oncraft.formula.expression

/**
 * Abstract syntax tree for formula expressions.
 */
sealed interface Expression {
    data class NumberLiteral(val value: Double) : Expression
    data class StringLiteral(val value: String) : Expression
    data class BooleanLiteral(val value: Boolean) : Expression
    data class VariableRef(val name: String) : Expression
    data class UnaryOp(val op: String, val operand: Expression) : Expression
    data class BinaryOp(
        val left: Expression,
        val op: String,
        val right: Expression
    ) : Expression
    data class FunctionCall(val name: String, val args: List<Expression>) : Expression
}
