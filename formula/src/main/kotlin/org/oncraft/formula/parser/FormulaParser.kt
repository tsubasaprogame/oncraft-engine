package org.oncraft.formula.parser

import org.oncraft.formula.FormulaException
import org.oncraft.formula.expression.Expression

/**
 * Recursive descent parser for formula expressions.
 *
 * Grammar (by precedence, low to high):
 *   expression  := orExpr
 *   orExpr      := andExpr ('||' andExpr)*
 *   andExpr     := equalityExpr ('&&' equalityExpr)*
 *   equalityExpr := comparisonExpr (('==' | '!=') comparisonExpr)*
 *   comparisonExpr := addExpr (('<' | '<=' | '>' | '>=') addExpr)*
 *   addExpr     := mulExpr (('+' | '-') mulExpr)*
 *   mulExpr     := unaryExpr (('*' | '/' | '%') unaryExpr)*
 *   unaryExpr   := ('-' | '!') unaryExpr | primary
 *   primary     := NUMBER | STRING | BOOL | IDENT | '(' expression ')' | IDENT '(' args ')'
 */
class FormulaParser(private val tokens: List<Token>) {

    private var pos = 0

    fun parse(): Expression {
        val expr = parseOr()
        expectEOF()
        return expr
    }

    private fun parseOr(): Expression {
        var left = parseAnd()
        while (currentOperator() == "||") {
            advance()
            val right = parseAnd()
            left = Expression.BinaryOp(left, "||", right)
        }
        return left
    }

    private fun parseAnd(): Expression {
        var left = parseEquality()
        while (currentOperator() == "&&") {
            advance()
            val right = parseEquality()
            left = Expression.BinaryOp(left, "&&", right)
        }
        return left
    }

    private fun parseEquality(): Expression {
        var left = parseComparison()
        while (currentOperator() in listOf("==", "!=")) {
            val op = advanceOperator()
            val right = parseComparison()
            left = Expression.BinaryOp(left, op, right)
        }
        return left
    }

    private fun parseComparison(): Expression {
        var left = parseAdd()
        while (currentOperator() in listOf("<", "<=", ">", ">=")) {
            val op = advanceOperator()
            val right = parseAdd()
            left = Expression.BinaryOp(left, op, right)
        }
        return left
    }

    private fun parseAdd(): Expression {
        var left = parseMul()
        while (currentOperator() in listOf("+", "-")) {
            val op = advanceOperator()
            val right = parseMul()
            left = Expression.BinaryOp(left, op, right)
        }
        return left
    }

    private fun parseMul(): Expression {
        var left = parseUnary()
        while (currentOperator() in listOf("*", "/", "%")) {
            val op = advanceOperator()
            val right = parseUnary()
            left = Expression.BinaryOp(left, op, right)
        }
        return left
    }

    private fun parseUnary(): Expression {
        if (currentOperator() in listOf("-", "!")) {
            val op = advanceOperator()
            val operand = parseUnary()
            return Expression.UnaryOp(op, operand)
        }
        return parsePrimary()
    }

    private fun parsePrimary(): Expression {
        val token = current()

        return when (token) {
            is Token.NumberLiteral -> {
                advance()
                Expression.NumberLiteral(token.value)
            }
            is Token.StringLiteral -> {
                advance()
                Expression.StringLiteral(token.value)
            }
            is Token.BooleanLiteral -> {
                advance()
                Expression.BooleanLiteral(token.value)
            }
            is Token.LParen -> {
                advance()
                val expr = parseOr()
                expectRParen()
                return expr
            }
            is Token.Identifier -> {
                val name = token.value
                advance()
                return if (current() is Token.LParen) {
                    advance() // consume '('
                    val args = parseArgumentList()
                    expectRParen()
                    Expression.FunctionCall(name, args)
                } else {
                    Expression.VariableRef(name)
                }
            }
            Token.EOF -> throw FormulaException("Unexpected end of input")
            else -> throw FormulaException("Unexpected token: $token")
        }
    }

    private fun parseArgumentList(): List<Expression> {
        val args = mutableListOf<Expression>()
        if (current() is Token.RParen) return args
        args.add(parseOr())
        while (current() is Token.Comma) {
            advance()
            args.add(parseOr())
        }
        return args
    }

    private fun current(): Token = tokens[pos]

    private fun peek(): Token = if (pos + 1 < tokens.size) tokens[pos + 1] else Token.EOF

    private fun advance(): Token = tokens[pos++]

    private fun currentOperator(): String? {
        return when (val t = current()) {
            is Token.Operator -> t.value
            else -> null
        }
    }

    private fun advanceOperator(): String {
        val op = currentOperator()
        if (op != null) {
            advance()
            return op
        }
        throw FormulaException("Expected operator but got ${current()}")
    }

    private fun expectRParen() {
        if (current() !is Token.RParen) {
            throw FormulaException("Expected ')' but got ${current()}")
        }
        advance()
    }

    private fun expectEOF() {
        if (current() != Token.EOF) {
            throw FormulaException("Unexpected token after expression: ${current()}")
        }
    }
}
