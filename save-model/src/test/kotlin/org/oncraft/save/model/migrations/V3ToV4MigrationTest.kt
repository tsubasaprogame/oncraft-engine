package org.oncraft.save.model.migrations

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.Result
import org.oncraft.save.model.GameSave
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class V3ToV4MigrationTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun v3_without_mission_log_adds_empty() {
        val playerNode = mapper.createObjectNode().apply {
            put("playerId", "p1")
            put("credits", 1000L)
        }
        val save = GameSave(
            formatVersion = 3,
            savedAt = "2026",
            sections = mapOf("player" to playerNode)
        )
        val result = V3ToV4Migration(mapper).migrate(save)
        assertTrue(result is Result.Success)
        val migrated = (result as Result.Success).value
        assertEquals(4, migrated.formatVersion)
        val player = migrated.sections["player"]!!
        assertTrue(player.has("missionLog"))
        val ml = player.get("missionLog")!!
        assertTrue(ml.has("active"))
        assertTrue(ml.has("completed"))
        assertTrue(ml.has("failed"))
    }

    @Test
    fun v3_with_mission_log_does_not_touch() {
        val activeArr = mapper.createArrayNode().apply {
            addObject().put("mission", "m1")
        }
        val existingMl = mapper.createObjectNode().apply {
            set<com.fasterxml.jackson.databind.node.ArrayNode>("active", activeArr)
        }
        val playerNode = mapper.createObjectNode()
        playerNode.put("playerId", "p1")
        playerNode.set<ObjectNode>("missionLog", existingMl)
        val save = GameSave(
            formatVersion = 3,
            savedAt = "2026",
            sections = mapOf("player" to playerNode)
        )
        val result = V3ToV4Migration(mapper).migrate(save)
        assertTrue(result is Result.Success)
        val migrated = (result as Result.Success).value
        assertEquals(4, migrated.formatVersion)
        val player = migrated.sections["player"]!!
        val ml = player.get("missionLog")!!
        assertTrue(ml.get("active").isArray)
        assertEquals(1, ml.get("active").size())
    }

    @Test
    fun missing_player_section_returns_version_4() {
        val save = GameSave(
            formatVersion = 3,
            savedAt = "2026",
            sections = mapOf("system" to mapper.createObjectNode())
        )
        val result = V3ToV4Migration(mapper).migrate(save)
        assertTrue(result is Result.Success)
        val migrated = (result as Result.Success).value
        assertEquals(4, migrated.formatVersion)
    }

    @Test
    fun mission_log_with_data_preserved() {
        val activeArr = mapper.createArrayNode().apply {
            val activeObj = mapper.createObjectNode().apply {
                put("mission", "delivery_1")
                put("status", "active")
            }
            add(activeObj)
        }
        val existingMl = mapper.createObjectNode().apply {
            set<com.fasterxml.jackson.databind.node.ArrayNode>("active", activeArr)
            set<com.fasterxml.jackson.databind.node.ArrayNode>("completed", mapper.createArrayNode())
            set<com.fasterxml.jackson.databind.node.ArrayNode>("failed", mapper.createArrayNode())
        }
        val playerNode = mapper.createObjectNode()
        playerNode.put("playerId", "p1")
        playerNode.set<ObjectNode>("missionLog", existingMl)
        val save = GameSave(
            formatVersion = 3,
            savedAt = "2026",
            sections = mapOf("player" to playerNode)
        )
        val result = V3ToV4Migration(mapper).migrate(save)
        assertTrue(result is Result.Success)
        val migrated = (result as Result.Success).value
        val player = migrated.sections["player"]!!
        val ml = player.get("missionLog")!!
        assertEquals(1, ml.get("active").size())
        assertEquals("delivery_1", ml.get("active").get(0).get("mission").asText())
    }
}
