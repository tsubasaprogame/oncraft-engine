package org.oncraft.formula

import org.oncraft.formula.Value.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class FormulaTest {

    private val context = object : FormulaContext {
        override fun getParameter(name: String): Value? = when (name) {
            "x" -> Number(10.0)
            "y" -> Number(5.0)
            "z" -> Number(3.0)
            "name" -> Str("hero")
            "alive" -> Bool(true)
            "empty" -> Str("")
            "zero" -> Number(0.0)
            else -> null
        }

        override fun hasParameter(name: String): Boolean = name in listOf("x", "y", "z", "name", "alive", "empty", "zero")

        override fun setParameter(name: String, value: Value) {
            // No-op for test
        }
    }

    // Literals
    @Test
    fun `parse and evaluate number literal`() {
        assertEquals(Number(42.0), Formula.evaluate("42", context))
        assertEquals(Number(3.14), Formula.evaluate("3.14", context))
        assertEquals(Number(0.0), Formula.evaluate("0", context))
    }

    @Test
    fun `parse and evaluate string literal`() {
        assertEquals(Str("hello"), Formula.evaluate("\"hello\"", context))
        assertEquals(Str(""), Formula.evaluate("\"\"", context))
    }

    @Test
    fun `parse and evaluate boolean literal`() {
        assertEquals(Bool(true), Formula.evaluate("true", context))
        assertEquals(Bool(false), Formula.evaluate("false", context))
    }

    // Variables
    @Test
    fun `parse and evaluate variable reference`() {
        assertEquals(Number(10.0), Formula.evaluate("x", context))
        assertEquals(Str("hero"), Formula.evaluate("name", context))
        assertEquals(Bool(true), Formula.evaluate("alive", context))
    }

    @Test
    fun `unknown variable throws exception`() {
        assertThrows(FormulaException::class.java) {
            Formula.evaluate("unknown", context)
        }
    }

    // Arithmetic
    @Test
    fun `addition`() {
        assertEquals(Number(15.0), Formula.evaluate("x + y", context))
        assertEquals(Number(5.0), Formula.evaluate("x - y", context))
        assertEquals(Number(50.0), Formula.evaluate("x * y", context))
        assertEquals(Number(2.0), Formula.evaluate("x / y", context))
        assertEquals(Number(0.0), Formula.evaluate("x % y", context))
    }

    @Test
    fun `string concatenation`() {
        // Need a context with two strings
        val strContext = object : FormulaContext {
            override fun getParameter(name: String): Value? = when (name) {
                "a" -> Str("hello")
                "b" -> Str(" world")
                else -> null
            }
            override fun hasParameter(name: String): Boolean = name in listOf("a", "b")
            override fun setParameter(name: String, value: Value) {}
        }
        assertEquals(Str("hello world"), Formula.evaluate("a + b", strContext))
    }

    // Comparison
    @Test
    fun `equality operators`() {
        assertEquals(Bool(true), Formula.evaluate("x == x", context))
        assertEquals(Bool(false), Formula.evaluate("x == y", context))
        assertEquals(Bool(true), Formula.evaluate("x != y", context))
        assertEquals(Bool(false), Formula.evaluate("x != x", context))
    }

    @Test
    fun `comparison operators`() {
        assertEquals(Bool(true), Formula.evaluate("x > y", context))
        assertEquals(Bool(true), Formula.evaluate("x >= y", context))
        assertEquals(Bool(true), Formula.evaluate("x >= x", context))
        assertEquals(Bool(true), Formula.evaluate("y < x", context))
        assertEquals(Bool(true), Formula.evaluate("y <= x", context))
        assertEquals(Bool(true), Formula.evaluate("y <= y", context))
    }

    // Boolean
    @Test
    fun `logical AND`() {
        assertEquals(Bool(true), Formula.evaluate("alive && true", context))
        assertEquals(Bool(false), Formula.evaluate("alive && false", context))
        assertEquals(Bool(false), Formula.evaluate("false && alive", context))
    }

    @Test
    fun `logical OR`() {
        assertEquals(Bool(true), Formula.evaluate("alive || false", context))
        assertEquals(Bool(true), Formula.evaluate("false || alive", context))
        assertEquals(Bool(false), Formula.evaluate("false || false", context))
    }

    // Unary
    @Test
    fun `unary minus`() {
        assertEquals(Number(-10.0), Formula.evaluate("-x", context))
        assertEquals(Number(10.0), Formula.evaluate("--x", context))
    }

    @Test
    fun `unary not`() {
        assertEquals(Bool(false), Formula.evaluate("!alive", context))
        assertEquals(Bool(true), Formula.evaluate("!!alive", context))
    }

    // Precedence
    @Test
    fun `operator precedence multiplication before addition`() {
        assertEquals(Number(25.0), Formula.evaluate("x + y * z", context)) // 10 + 5 * 3 = 25
        assertEquals(Number(45.0), Formula.evaluate("(x + y) * z", context)) // (10 + 5) * 3 = 45
    }

    @Test
    fun `operator precedence boolean operators`() {
        val boolContext = object : FormulaContext {
            override fun getParameter(name: String): Value? = when (name) {
                "a" -> Bool(true)
                "b" -> Bool(true)
                "c" -> Bool(false)
                else -> null
            }
            override fun hasParameter(name: String): Boolean = name in listOf("a", "b", "c")
            override fun setParameter(name: String, value: Value) {}
        }
        // && has higher precedence than ||
        assertEquals(Bool(true), Formula.evaluate("a || b && c", boolContext)) // a || (b && c) = true
    }

    // Built-in functions
    @Test
    fun `min function`() {
        assertEquals(Number(5.0), Formula.evaluate("min(x, y)", context))
        assertEquals(Number(3.0), Formula.evaluate("min(y, z)", context))
    }

    @Test
    fun `max function`() {
        assertEquals(Number(10.0), Formula.evaluate("max(x, y)", context))
        assertEquals(Number(5.0), Formula.evaluate("max(y, z)", context))
    }

    @Test
    fun `abs function`() {
        val negContext = object : FormulaContext {
            override fun getParameter(name: String): Value? = when (name) {
                "a" -> Number(-42.0)
                "b" -> Number(42.0)
                else -> null
            }
            override fun hasParameter(name: String): Boolean = name in listOf("a", "b")
            override fun setParameter(name: String, value: Value) {}
        }
        assertEquals(Number(42.0), Formula.evaluate("abs(a)", negContext))
        assertEquals(Number(42.0), Formula.evaluate("abs(b)", negContext))
    }

    @Test
    fun `random function returns number in range`() {
        // Just check it returns a number, not the exact value since it's random
        val result = Formula.evaluate("random(1, 10)", context)
        assertTrue(result is Value.Number)
        val v = (result as Value.Number).value
        assertTrue(v >= 1.0 && v <= 10.0)
    }

    @Test
    fun `has function`() {
        assertEquals(Bool(true), Formula.evaluate("has(\"x\")", context))
        assertEquals(Bool(false), Formula.evaluate("has(\"unknown\")", context))
    }

    // Parentheses
    @Test
    fun `parentheses override precedence`() {
        assertEquals(Number(45.0), Formula.evaluate("(x + y) * z", context)) // (10 + 5) * 3 = 45
        assertEquals(Number(25.0), Formula.evaluate("x + (y * z)", context)) // 10 + (5 * 3) = 25
    }

    // Complex expressions
    @Test
    fun `complex expression with multiple operators`() {
        // x > y && x < 20 && alive
        assertEquals(Bool(true), Formula.evaluate("x > y && x < 20 && alive", context))
        assertEquals(Bool(false), Formula.evaluate("x < y || z > 10", context))
    }

    // Strict Bool type checking for && and ||
    @Test
    fun `&& and || require strict Bool operands`() {
        // Number with && should throw
        assertThrows(FormulaException::class.java) {
            Formula.evaluate("x && true", context)
        }
        // String with || should throw
        assertThrows(FormulaException::class.java) {
            Formula.evaluate("name || false", context)
        }
    }

    // Short-circuit evaluation
    @Test
    fun `short-circuit && skips right side when left is false`() {
        // false && (x / 0) — right side should NOT be evaluated
        assertEquals(Bool(false), Formula.evaluate("false && (x / 0 > 0)", context))
    }

    @Test
    fun `short-circuit || skips right side when left is true`() {
        // true || (x / 0) — right side should NOT be evaluated
        assertEquals(Bool(true), Formula.evaluate("true || (x / 0 > 0)", context))
    }

    @Test
    fun `short-circuit && evaluates right side when left is true`() {
        // true && (x / 0) — right side IS evaluated, should throw
        assertThrows(FormulaException::class.java) {
            Formula.evaluate("true && (x / 0 > 0)", context)
        }
    }

    @Test
    fun `short-circuit || evaluates right side when left is false`() {
        // false || (x / 0) — right side IS evaluated, should throw
        assertThrows(FormulaException::class.java) {
            Formula.evaluate("false || (x / 0 > 0)", context)
        }
    }

    // Error cases
    @Test
    fun `division by zero throws exception`() {
        assertThrows(FormulaException::class.java) {
            Formula.evaluate("x / 0", context)
        }
    }

    @Test
    fun `type mismatch in arithmetic throws exception`() {
        val mixedContext = object : FormulaContext {
            override fun getParameter(name: String): Value? = when (name) {
                "s" -> Str("text")
                "n" -> Number(10.0)
                else -> null
            }
            override fun hasParameter(name: String): Boolean = name in listOf("s", "n")
            override fun setParameter(name: String, value: Value) {}
        }
        assertThrows(FormulaException::class.java) {
            Formula.evaluate("s + n", mixedContext)
        }
    }

    @Test
    fun `unknown function throws exception`() {
        assertThrows(FormulaException::class.java) {
            Formula.evaluate("unknown_func()", context)
        }
    }
}
