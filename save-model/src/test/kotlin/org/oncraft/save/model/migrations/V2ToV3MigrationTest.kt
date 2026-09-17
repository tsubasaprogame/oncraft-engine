package org.oncraft.save.model.migrations

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.Result
import org.oncraft.save.model.GameSave
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class V2ToV3MigrationTest {

    private val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())

    @Test
    fun `v2 with shipId migrates to v3 with ship object`() {
        val playerNode = mapper.createObjectNode().apply {
            put("playerId", "p1")
            put("shipId", "starter_ship")
        }
        val save = GameSave(
            formatVersion = 2, savedAt = "2026",
            sections = mapOf("player" to playerNode)
        )
        val result = V2ToV3Migration(mapper).migrate(save)
        assertTrue(result is Result.Success)
        val migrated = (result as Result.Success).value
        assertEquals(3, migrated.formatVersion)
        val newPlayer = migrated.sections["player"]!!
        assertFalse(newPlayer.has("shipId"))
        assertTrue(newPlayer.has("ship"))
        assertEquals("starter_ship", newPlayer.get("ship").get("templateId").asText())
    }

    @Test
    fun `v2 without shipId migrates to v3 without ship`() {
        val playerNode = mapper.createObjectNode().apply {
            put("playerId", "p1")
        }
        val save = GameSave(
            formatVersion = 2, savedAt = "2026",
            sections = mapOf("player" to playerNode)
        )
        val result = V2ToV3Migration(mapper).migrate(save)
        assertTrue(result is Result.Success)
        val migrated = (result as Result.Success).value
        assertEquals(3, migrated.formatVersion)
        assertFalse(migrated.sections["player"]!!.has("ship"))
    }

    @Test
    fun `v2 with null shipId migrates without ship`() {
        val playerNode = mapper.createObjectNode().apply {
            put("playerId", "p1")
            putNull("shipId")
        }
        val save = GameSave(
            formatVersion = 2, savedAt = "2026",
            sections = mapOf("player" to playerNode)
        )
        val result = V2ToV3Migration(mapper).migrate(save) as Result.Success
        assertEquals(3, result.value.formatVersion)
        assertFalse(result.value.sections["player"]!!.has("ship"))
    }

    @Test
    fun `migration idempotent when ship already present`() {
        val playerNode = mapper.createObjectNode().apply {
            put("playerId", "p1")
            set<ObjectNode>("ship", mapper.createObjectNode().apply {
                put("templateId", "starter")
            })
        }
        val save = GameSave(
            formatVersion = 2, savedAt = "2026",
            sections = mapOf("player" to playerNode)
        )
        val result = V2ToV3Migration(mapper).migrate(save) as Result.Success
        assertEquals(3, result.value.formatVersion)
        // shipId отсутствует, ship на месте
        assertTrue(result.value.sections["player"]!!.has("ship"))
    }

    @Test
    fun `v2 without player section migrates to v3`() {
        val save = GameSave(
            formatVersion = 2, savedAt = "2026",
            sections = emptyMap()
        )
        val result = V2ToV3Migration(mapper).migrate(save) as Result.Success
        assertEquals(3, result.value.formatVersion)
    }
}
