package org.oncraft.save.model.migrations

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.Result
import org.oncraft.save.model.GameSave
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class V1ToV2MigrationTest {

    private val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())

    @Test
    fun `migration converts map inventory to slots`() {
        val playerNode = mapper.createObjectNode().apply {
            put("playerId", "p1")
            put("name", "Ranger")
            put("credits", 1000L)
            val inv = mapper.createObjectNode().apply {
                put("iron", 5)
                put("gold", 2)
            }
            set<ObjectNode>("inventory", inv)
            set<ObjectNode>("reputation", mapper.createObjectNode())
            put("shipId", "starter")
            put("version", 0L)
        }
        val save = GameSave(
            formatVersion = 1,
            savedAt = "2026-01-01",
            playerName = "Ranger",
            sections = mapOf("player" to playerNode)
        )
        val migration = V1ToV2Migration(mapper)
        val result = migration.migrate(save)
        assertTrue(result is Result.Success)
        val migrated = (result as Result.Success).value
        assertEquals(2, migrated.formatVersion)

        val newPlayer = migrated.sections["player"]!!
        val newInventory = newPlayer.get("inventory")!!
        assertTrue(newInventory.has("slots"))
        val slots = newInventory.get("slots")!!
        assertEquals(2, slots.size())
    }

    @Test
    fun `migration is idempotent for new format`() {
        val playerNode = mapper.createObjectNode().apply {
            val inv = mapper.createObjectNode().apply {
                set<ObjectNode>("slots", mapper.createObjectNode())
            }
            set<ObjectNode>("inventory", inv)
        }
        val save = GameSave(
            formatVersion = 1,
            savedAt = "2026-01-01",
            sections = mapOf("player" to playerNode)
        )
        val migration = V1ToV2Migration(mapper)
        val result = migration.migrate(save)
        assertTrue(result is Result.Success)
        val migrated = (result as Result.Success).value
        assertEquals(2, migrated.formatVersion)
    }

    @Test
    fun `migration handles empty inventory`() {
        val playerNode = mapper.createObjectNode().apply {
            set<ObjectNode>("inventory", mapper.createObjectNode())
        }
        val save = GameSave(
            formatVersion = 1,
            savedAt = "2026-01-01",
            sections = mapOf("player" to playerNode)
        )
        val result = V1ToV2Migration(mapper).migrate(save)
        assertTrue(result is Result.Success)
    }

    @Test
    fun `migration skips zero count`() {
        val playerNode = mapper.createObjectNode().apply {
            val inv = mapper.createObjectNode().apply {
                put("iron", 5)
                put("ghost", 0)
            }
            set<ObjectNode>("inventory", inv)
        }
        val save = GameSave(
            formatVersion = 1,
            savedAt = "2026-01-01",
            sections = mapOf("player" to playerNode)
        )
        val result = V1ToV2Migration(mapper).migrate(save) as Result.Success
        val slots = result.value.sections["player"]!!
            .get("inventory")!!.get("slots")!!
        assertEquals(1, slots.size())
    }

    @Test
    fun `migration skips player without inventory`() {
        val playerNode = mapper.createObjectNode()
        val save = GameSave(
            formatVersion = 1,
            savedAt = "2026-01-01",
            sections = mapOf("player" to playerNode)
        )
        val result = V1ToV2Migration(mapper).migrate(save)
        assertTrue(result is Result.Success)
    }
}
