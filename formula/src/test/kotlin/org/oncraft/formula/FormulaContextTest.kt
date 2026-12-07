package org.oncraft.formula

import org.oncraft.formula.Value.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class FormulaContextTest {

    private val context = object : FormulaContext {
        override fun getParameter(name: String): Value? = when (name) {
            "hp" -> Number(100.0)
            "name" -> Str("hero")
            "alive" -> Bool(true)
            else -> null
        }

        override fun hasParameter(name: String): Boolean = name in listOf("hp", "name", "alive")

        override fun setParameter(name: String, value: Value) {
            // No-op for test
        }
    }

    @Test
    fun `getParameter returns correct values`() {
        assertEquals(Number(100.0), context.getParameter("hp"))
        assertEquals(Str("hero"), context.getParameter("name"))
        assertEquals(Bool(true), context.getParameter("alive"))
    }

    @Test
    fun `getParameter returns null for unknown parameter`() {
        assertNull(context.getParameter("unknown"))
    }

    @Test
    fun `hasParameter returns true for existing parameters`() {
        assertTrue(context.hasParameter("hp"))
        assertTrue(context.hasParameter("name"))
        assertTrue(context.hasParameter("alive"))
    }

    @Test
    fun `hasParameter returns false for unknown parameters`() {
        assertFalse(context.hasParameter("unknown"))
    }

    @Test
    fun `setParameter does not throw`() {
        assertDoesNotThrow {
            context.setParameter("test", Number(42.0))
        }
    }
}
