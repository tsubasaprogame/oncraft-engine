package org.oncraft.quest.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class ParameterTest {

    @ParameterizedTest
    @EnumSource(ParameterType::class)
    fun `All parameter types exist`(type: ParameterType) {
        val param = Parameter("p1", type, 0)
        assertEquals(type, param.type)
    }

    @Test
    fun `Parameter with critical flag`() {
        val param = Parameter("hp", ParameterType.NUMBER, 100, critical = true)
        assertTrue(param.critical)
        assertEquals(100, param.initialValue)
    }

    @Test
    fun `Parameter with min and max`() {
        val param = Parameter("score", ParameterType.NUMBER, 0, minValue = 0.0, maxValue = 1000.0)
        assertEquals(0.0, param.minValue)
        assertEquals(1000.0, param.maxValue)
    }

    @Test
    fun `Parameter throws on blank id`() {
        val exception = assertThrows(IllegalArgumentException::class.java) {
            Parameter("", ParameterType.STRING, "x")
        }
        assertEquals("Parameter id must not be blank", exception.message)
    }

    @Test
    fun `Parameter throws on invalid range`() {
        val exception = assertThrows(IllegalArgumentException::class.java) {
            Parameter("x", ParameterType.NUMBER, 0, minValue = 10.0, maxValue = 5.0)
        }
        assertEquals("minValue must be <= maxValue", exception.message)
    }
}
