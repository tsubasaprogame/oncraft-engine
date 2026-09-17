package org.oncraft.blueprint.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BlueprintSerializationTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `SHIP blueprint round-trip`() {
        val original = EntityBlueprint(
            id = "pirate_raider_basic",
            kind = BlueprintKind.SHIP,
            displayName = "Basic Pirate Raider",
            ship = ShipBlueprint(
                templateId = "raider_ship",
                customName = "Pirate Raider",
                stats = mapOf("hullHp" to 80)
            ),
            pilot = PilotBlueprint(
                templateId = "aggressive_pirate",
                skills = mapOf("gunnery" to 7)
            ),
            inventory = listOf(
                ItemRef("laser_mk1", count = 1, equipped = true),
                ItemRef("missile_light", count = 2)
            ),
            loot = listOf(
                LootEntry("credits", min = 50, max = 150, chance = 1.0),
                LootEntry("laser_mk1", chance = 0.3)
            ),
            faction = "pirates",
            reputation = mapOf("pirates" to 50, "traders" to -30),
            behavior = "aggressive",
            dialogue = "pirate_taunt_1",
            voiceProfile = "pirate_gruff"
        )

        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, EntityBlueprint::class.java)

        assertEquals(original, restored)
    }

    @Test
    fun `NPC blueprint round-trip without ship`() {
        val original = EntityBlueprint(
            id = "barman_starter",
            kind = BlueprintKind.NPC,
            displayName = "Barman",
            pilot = PilotBlueprint(
                templateId = "barman_template"
            ),
            faction = "traders",
            dialogue = "barman_dialogue_1"
        )

        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, EntityBlueprint::class.java)

        assertEquals(original, restored)
        assertNull(restored.ship)
    }

    @Test
    fun `STATION blueprint round-trip`() {
        val original = EntityBlueprint(
            id = "space_station_alpha",
            kind = BlueprintKind.STATION,
            displayName = "Alpha Station",
            faction = "alliance",
            dialogue = "station_dialogue_1"
        )

        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, EntityBlueprint::class.java)

        assertEquals(original, restored)
    }

    @Test
    fun `JSON contains kind SHIP`() {
        val original = EntityBlueprint(
            id = "test",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("ship_template")
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"kind\":\"SHIP\"") || json.contains("\"kind\" : \"SHIP\""))
    }

    @Test
    fun `JSON contains kind NPC`() {
        val original = EntityBlueprint(
            id = "test",
            kind = BlueprintKind.NPC,
            pilot = PilotBlueprint("npc_template")
        )
        val json = mapper.writeValueAsString(original)
        assertTrue(json.contains("\"kind\":\"NPC\"") || json.contains("\"kind\" : \"NPC\""))
    }

    @Test
    fun `JSON does not contain computed getters`() {
        val original = EntityBlueprint(
            id = "test",
            kind = BlueprintKind.SHIP,
            ship = ShipBlueprint("ship_template"),
            pilot = PilotBlueprint("npc_template"),
            inventory = listOf(ItemRef("item1")),
            loot = listOf(LootEntry("loot1"))
        )
        val json = mapper.writeValueAsString(original)
        assertFalse(json.contains("\"hasShip\""))
        assertFalse(json.contains("\"hasPilot\""))
        assertFalse(json.contains("\"hasLoot\""))
        assertFalse(json.contains("\"hasInventory\""))
    }

    @Test
    fun `LootEntry round-trip`() {
        val original = LootEntry(
            templateId = "credits",
            min = 50,
            max = 150,
            chance = 1.0
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, LootEntry::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `ShipBlueprint round-trip`() {
        val original = ShipBlueprint(
            templateId = "raider_ship",
            customName = "Pirate Raider",
            stats = mapOf("hullHp" to 80)
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ShipBlueprint::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `PilotBlueprint round-trip`() {
        val original = PilotBlueprint(
            templateId = "aggressive_pirate",
            skills = mapOf("gunnery" to 7)
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, PilotBlueprint::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `ItemRef round-trip`() {
        val original = ItemRef(
            templateId = "laser_mk1",
            count = 1,
            equipped = true
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, ItemRef::class.java)
        assertEquals(original, restored)
    }

    @Test
    fun `EntityBlueprint with defaults`() {
        val original = EntityBlueprint(
            id = "minimal",
            kind = BlueprintKind.NPC
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue(json, EntityBlueprint::class.java)
        assertEquals(original, restored)
        assertEquals("", restored.displayName)
        assertTrue(restored.inventory.isEmpty())
        assertTrue(restored.loot.isEmpty())
        assertTrue(restored.reputation.isEmpty())
    }
}
