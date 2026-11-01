package org.oncraft.player.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemFactory
import org.oncraft.ship.model.ShipInstance
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerStateSerializationTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `round-trip with empty inventory and null ship`() {
        val original = PlayerState.Active(
            playerId = "test_player",
            name = "Ranger",
            credits = 1000L,
            inventory = Inventory.EMPTY,
            reputation = emptyMap(),
            ship = null,
            version = 0L
        )
        val json = mapper.writeValueAsString(original)

        val restored = mapper.readValue(json, PlayerState::class.java)

        assertEquals(original, restored)
        assertEquals("test_player", restored.playerId)
        assertEquals("Ranger", restored.name)
        assertEquals(1000L, restored.credits)
        assertEquals(0, (restored as PlayerState.Active).inventory.size)
        assertEquals(emptyMap<String, Int>(), restored.reputation)
        assertEquals(null, restored.ship)
        assertEquals(0L, restored.version)
    }

    @Test
    fun `round-trip with inventory items`() {
        val inv = Inventory.EMPTY
            .add(ItemFactory.create("iron", count = 10))
            .add(ItemFactory.create("gold", count = 3))
        val original = PlayerState.Active(
            playerId = "test_player",
            name = "Trader",
            credits = 5000L,
            inventory = inv,
            reputation = emptyMap(),
            ship = null,
            version = 1L
        )
        val json = mapper.writeValueAsString(original)

        val restored = mapper.readValue(json, PlayerState::class.java) as PlayerState.Active

        assertEquals(original, restored)
        assertEquals(2, restored.inventory.size)
        assertEquals(1L, restored.version)
    }

    @Test
    fun `round-trip with ship`() {
        val ship = ShipInstance(
            id = "s1",
            templateId = "freighter",
            name = "Freighter",
            hullHp = 200,
            maxHullHp = 200,
            shieldHp = 100,
            maxShieldHp = 100,
            fuel = 50.0,
            maxFuel = 50.0,
            cargoCapacity = 20,
            speed = 8
        )
        val original = PlayerState.Active(
            playerId = "test_player",
            name = "Captain",
            credits = 5000L,
            inventory = Inventory.EMPTY,
            reputation = emptyMap(),
            ship = ship,
            version = 1L
        )
        val json = mapper.writeValueAsString(original)

        val restored = mapper.readValue(json, PlayerState::class.java) as PlayerState.Active

        assertEquals(original, restored)
        assertEquals(ship, restored.activeShip)
        assertEquals("freighter", restored.activeShip!!.templateId)
    }

    @Test
    fun `deserialize Active without reputation field`() {
        val json = """
        {
          "type": "active",
          "playerId": "p1",
          "name": "Ranger",
          "credits": 1000,
          "inventory": { "slots": {} },
          "version": 0
        }
        """.trimIndent()
        val state = mapper.readValue(json, PlayerState::class.java)
        assertTrue(state is PlayerState.Active)
        assertTrue(state.reputation.isEmpty())
        assertEquals(null, (state as PlayerState.Active).ship)
    }

    @Test
    fun `round-trip with version 42`() {
        val original = PlayerState.Active(
            playerId = "test_player",
            name = "Veteran",
            credits = 99999L,
            inventory = Inventory.EMPTY,
            reputation = mapOf("pirates" to -10, "alliance" to 25),
            ship = null,
            version = 42L
        )
        val json = mapper.writeValueAsString(original)

        val restored = mapper.readValue(json, PlayerState::class.java) as PlayerState.Active

        assertEquals(42L, restored.version)
        assertEquals(mapOf("pirates" to -10, "alliance" to 25), restored.reputation)
    }

    @Test
    fun `round-trip with brokenRefs`() {
        val original = PlayerState.Active(
            playerId = "test_player",
            name = "Ranger",
            credits = 1000L,
            inventory = Inventory.EMPTY,
            reputation = emptyMap(),
            ship = null,
            version = 1L,
            brokenRefs = listOf("mission_giver_001", "blueprint_fp_002")
        )
        val json = mapper.writeValueAsString(original)

        val restored = mapper.readValue(json, PlayerState::class.java) as PlayerState.Active

        assertEquals(original, restored)
        assertEquals(2, restored.brokenRefs.size)
        assertEquals("mission_giver_001", restored.brokenRefs[0])
        assertEquals("blueprint_fp_002", restored.brokenRefs[1])
    }

    @Test
    fun `deserialize Active without brokenRefs field`() {
        val json = """
        {
          "type": "active",
          "playerId": "p1",
          "name": "Ranger",
          "credits": 1000,
          "inventory": { "slots": {} },
          "version": 0
        }
        """.trimIndent()
        val state = mapper.readValue(json, PlayerState::class.java)
        assertTrue(state is PlayerState.Active)
        assertEquals(emptyList<String>(), (state as PlayerState.Active).brokenRefs)
    }

    @Test
    fun `deserialize legacy save with only ship field`() {
        val json = """
        {
          "type": "active",
          "playerId": "p1",
          "name": "Ranger",
          "credits": 1000,
          "inventory": { "slots": {} },
          "ship": {
            "id": "s1",
            "templateId": "cruiser",
            "name": "Cruiser",
            "hullHp": 150, "maxHullHp": 150,
            "shieldHp": 75, "maxShieldHp": 75,
            "fuel": 30.0, "maxFuel": 30.0,
            "cargoCapacity": 10, "speed": 5,
            "stats": {}
          },
          "version": 1
        }
        """.trimIndent()
        val state = mapper.readValue(json, PlayerState::class.java) as PlayerState.Active

        assertEquals("s1", state.ship?.id)
        assertEquals(0, state.ships.size)
        assertEquals(null, state.activeShipId)
        assertEquals("s1", state.activeShip?.id)
    }
}
