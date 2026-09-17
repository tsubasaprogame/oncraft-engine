package org.oncraft.formula

import org.oncraft.formula.Value.Bool
import org.oncraft.formula.Value.Number
import org.oncraft.formula.Value.Str
import org.oncraft.formula.Value.Null
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class ValueTest {

    @Test
    fun `Number toAny returns Double`() {
        val v: Value = Number(42.0)
        assertEquals(42.0, v.toAny())
    }

    @Test
    fun `Str toAny returns String`() {
        val v: Value = Str("hello")
        assertEquals("hello", v.toAny())
    }

    @Test
    fun `Bool toAny returns Boolean`() {
        val v: Value = Bool(true)
        assertEquals(true, v.toAny())
    }

    @Test
    fun `Null toAny returns empty string`() {
        val v: Value = Null
        assertEquals("", v.toAny())
    }

    @Test
    fun `Truthy values - non-zero number, non-empty string, true`() {
        assertTrue(Number(1.0).isTruthy)
        assertTrue(Str("text").isTruthy)
        assertTrue(Bool(true).isTruthy)
    }

    @Test
    fun `Falsy values - zero, empty string, false, null`() {
        assertFalse(Number(0.0).isTruthy)
        assertFalse(Str("").isTruthy)
        assertFalse(Bool(false).isTruthy)
        assertFalse(Null.isTruthy)
    }
}
