package org.oncraft.save.model

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GameSaveTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())

    @Test
    fun `round-trip with empty sections`() {
        val original = GameSave(
            formatVersion = 1,
            savedAt = "2026-09-16T00:00:00Z",
            playerName = "Ranger",
            sections = emptyMap()
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, GameSave::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `round-trip with sections`() {
        val playerSection = mapper.createObjectNode().apply {
            put("credits", 1000L)
            put("name", "Ranger")
        }
        val questSection = mapper.createObjectNode().apply {
            put("questId", "example")
            put("locationId", "cave")
        }
        val original = GameSave(
            savedAt = "2026-09-16T00:00:00Z",
            playerName = "Ranger",
            sections = mapOf(
                "player" to playerSection,
                "quest" to questSection
            )
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, GameSave::class.java)

        assertEquals(2, restored.sections.size)
        assertEquals(1000L, restored.sections["player"]!!.get("credits").asLong())
        assertEquals("cave", restored.sections["quest"]!!.get("locationId").asText())
    }

    @Test
    fun `unknown sections are preserved`() {
        // Симулируем save из будущей версии с секцией "combat",
        // которую этот код не знает
        val json = """
        {
          "formatVersion": 1,
          "savedAt": "2026-09-16T00:00:00Z",
          "playerName": "Ranger",
          "sections": {
            "player": { "credits": 500 },
            "future_combat": { "enemyHp": 42 },
            "future_voice": { "voiceId": "pirate" }
          }
        }
        """.trimIndent()

        val save = mapper.readValue(json, GameSave::class.java)

        assertEquals(3, save.sections.size)
        assertTrue(save.sections.containsKey("future_combat"))
        assertEquals(42, save.sections["future_combat"]!!.get("enemyHp").asInt())
        assertTrue(save.sections.containsKey("future_voice"))
    }
}
