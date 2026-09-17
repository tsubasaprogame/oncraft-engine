package org.oncraft.formula.parser

import org.oncraft.formula.FormulaException

/**
 * Lexer for formula expressions.
 * Converts input string into a list of tokens.
 */
object FormulaLexer {

    fun tokenize(input: String): List<Token> {
        val tokens = mutableListOf<Token>()
        var i = 0
        val chars = input.toCharArray()

        while (i < chars.size) {
            val c = chars[i]

            // Skip whitespace
            if (c.isWhitespace()) {
                i++
                continue
            }

            // Skip single-line comments
            if (c == '/' && i + 1 < chars.size && chars[i + 1] == '/') {
                while (i < chars.size && chars[i] != '\n') i++
                continue
            }

            // String literal
            if (c == '"') {
                val sb = StringBuilder()
                i++
                while (i < chars.size && chars[i] != '"') {
                    if (chars[i] == '\\' && i + 1 < chars.size) {
                        i++
                        sb.append(chars[i])
                    } else {
                        sb.append(chars[i])
                    }
                    i++
                }
                if (i >= chars.size) throw FormulaException("Unterminated string literal")
                i++ // skip closing quote
                tokens.add(Token.StringLiteral(sb.toString()))
                continue
            }

            // Number literal
            if (c.isDigit() || (c == '.' && i + 1 < chars.size && chars[i + 1].isDigit())) {
                val start = i
                while (i < chars.size && (chars[i].isDigit() || chars[i] == '.')) i++
                val numStr = chars.sliceArray(start until i).joinToString("")
                tokens.add(Token.NumberLiteral(numStr.toDouble()))
                continue
            }

            // Identifier or keyword
            if (c.isLetter() || c == '_') {
                val start = i
                while (i < chars.size && (chars[i].isLetterOrDigit() || chars[i] == '_')) i++
                val word = chars.sliceArray(start until i).joinToString("")
                when (word.lowercase()) {
                    "true" -> tokens.add(Token.BooleanLiteral(true))
                    "false" -> tokens.add(Token.BooleanLiteral(false))
                    else -> tokens.add(Token.Identifier(word))
                }
                continue
            }

            // Two-character operators
            if (i + 1 < chars.size) {
                val two = chars.sliceArray(i until i + 2).joinToString("")
                when (two) {
                    "<=", ">=", "==", "!=", "&&", "||" -> {
                        tokens.add(Token.Operator(two))
                        i += 2
                        continue
                    }
                }
            }

            // Single-character operators and symbols
            when (c) {
                '<' -> tokens.add(Token.Operator("<"))
                '>' -> tokens.add(Token.Operator(">"))
                '!' -> tokens.add(Token.Operator("!"))
                '+' -> tokens.add(Token.Operator("+"))
                '-' -> tokens.add(Token.Operator("-"))
                '*' -> tokens.add(Token.Operator("*"))
                '/' -> tokens.add(Token.Operator("/"))
                '%' -> tokens.add(Token.Operator("%"))
                '(' -> tokens.add(Token.LParen)
                ')' -> tokens.add(Token.RParen)
                ',' -> tokens.add(Token.Comma)
                else -> throw FormulaException("Unexpected character: '$c'")
            }
            i++
        }

        tokens.add(Token.EOF)
        return tokens
    }
}
