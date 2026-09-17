package org.oncraft.app.save.sections

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import kotlin.test.Test
import kotlin.test.assertEquals

class SaveSectionsTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())

    @Test
    fun `PlayerSaveSection serializes to JsonNode`() {
        val initial = PlayerState.Active(
            playerId = "p1",
            name = "Ranger",
            credits = 1000L,
            inventory = Inventory.EMPTY,
            reputation = emptyMap(),
            shipId = "starter",
            version = 0L
        )
        val engine = PlayerEngine("p1", initial)
        val section = PlayerSaveSection(engine)

        val json = mapper.valueToTree<JsonNode>(section.serialize())

        assertEquals("p1", json.get("playerId").asText())
        assertEquals(1000L, json.get("credits").asLong())
        assertEquals("Ranger", json.get("name").asText())
    }

    @Test
    fun `PlayerSaveSection sectionId is player`() {
        val engine = PlayerEngine(
            "p1",
            PlayerState.Active("p1", "R", 0L, Inventory.EMPTY, emptyMap(), "s", 0L)
        )
        assertEquals("player", PlayerSaveSection(engine).sectionId)
        assertEquals(1, PlayerSaveSection(engine).sectionVersion)
    }
}
