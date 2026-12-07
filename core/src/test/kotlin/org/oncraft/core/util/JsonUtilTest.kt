package org.oncraft.core.util

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

data class SimpleDto(val name: String, val age: Int, val extra: String? = null)

class JsonUtilTest {

    @Test
    fun `toJson serializes data class`() {
        val dto = SimpleDto("Alice", 30)
        val json = JsonUtil.toJson(dto)
        assertTrue(json.contains("Alice"))
        assertTrue(json.contains("30"))
        assertTrue(json.contains("name"))
        assertTrue(json.contains("age"))
    }

    @Test
    fun `fromJson deserializes data class`() {
        val json = """{"name":"Bob","age":25}"""
        val dto: SimpleDto = JsonUtil.fromJson(json)
        assertEquals("Bob", dto.name)
        assertEquals(25, dto.age)
    }

    @Test
    fun `fromJson ignores unknown properties`() {
        val json = """{"name":"Carol","age":20,"unknownField":"ignored"}"""
        val dto: SimpleDto = JsonUtil.fromJson(json)
        assertEquals("Carol", dto.name)
        assertEquals(20, dto.age)
    }

    @Test
    fun `toJsonPretty produces indented output`() {
        val dto = SimpleDto("Dave", 40)
        val json = JsonUtil.toJsonPretty(dto)
        assertTrue(json.contains("\n"))
        assertTrue(json.contains("  "))
    }
}
