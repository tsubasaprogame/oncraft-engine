package org.oncraft.character.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CharacterSerializationTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `round-trip`() {
        val original = CharacterInstance(
            id = "c1",
            templateId = "warrior",
            name = "Warrior",
            hp = 150,
            maxHp = 150,
            level = 5,
            xp = 1000L,
            attackPower = 10,
            attackRange = 2,
            coordinates = org.oncraft.entity.model.Coordinates(3, 4),
            speed = 6,
            stats = mapOf("strength" to 8, "agility" to 6)
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, CharacterInstance::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `json does not contain isAlive`() {
        val original = CharacterInstance(id = "c1", templateId = "warrior", hp = 50)
        val json = mapper.writeValueAsString(original)
        assertFalse(json.contains("\"isAlive\""), "JSON must not contain 'isAlive'")
    }

    @Test
    fun `json contains level xp stats coordinates`() {
        val original = CharacterInstance(
            id = "c1",
            templateId = "warrior",
            hp = 100,
            maxHp = 100,
            level = 3,
            xp = 500L,
            stats = mapOf("str" to 7),
            coordinates = org.oncraft.entity.model.Coordinates(1, 2)
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"level\""))
        assertTrue(json.contains("\"xp\""))
        assertTrue(json.contains("\"stats\""))
        assertTrue(json.contains("\"coordinates\""))
    }
}
