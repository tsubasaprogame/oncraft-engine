package org.oncraft.formula.parser

/**
 * Token types for formula lexer.
 */
sealed interface Token {
    data class NumberLiteral(val value: Double) : Token
    data class StringLiteral(val value: String) : Token
    data class BooleanLiteral(val value: Boolean) : Token
    data class Identifier(val value: String) : Token
    data class Operator(val value: String) : Token
    object LParen : Token
    object RParen : Token
    object Comma : Token
    object EOF : Token
}
